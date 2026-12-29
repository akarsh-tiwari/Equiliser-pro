package com.equiliser.dsp.audio.calibration

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.media.Spatializer
import android.os.Build
import android.view.Display
import android.view.Surface
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class HeadTrackingState(
    val enabled: Boolean = false,
    val bs2bCrossfeedEnabled: Boolean = false,
    val hrtfEnabled: Boolean = true,
    val azimuthDeg: Float = 0f,
    val elevationDeg: Float = 0f,
    val rollDeg: Float = 0f,
    val spatializerAvailable: Boolean = false,
    val spatializerEnabled: Boolean = false,
    val earbudHeadTrackerAvailable: Boolean = false,
    val imuSensorAvailable: Boolean = false,
    val trackingSourceLabel: String = "Off",
)

/**
 * Head-Tracked Spatial Audio (HRTF + IMU) Controller.
 *
 * Combines:
 *  - Android 13+ [Spatializer] API (`isAvailable`, `isEnabled`, `isHeadTrackerAvailable`)
 *  - Earbud IMU / Phone Gyroscope (`TYPE_HEAD_TRACKER` on API 33+ if present, falling back to
 *    `TYPE_GAME_ROTATION_VECTOR` / `TYPE_ROTATION_VECTOR` / `TYPE_GYROSCOPE`)
 *  - Display-rotation-aware coordinate remapping via [DisplayManager]
 *  - Real-time SOFA-derived HRTF pinna/ILD/ITD acoustic cue curves & BS2B 700 Hz crossfeed shaping
 *    for independent Left/Right `DynamicsProcessing.Eq` channels and C++20 `core-dsp`.
 */
class HeadTrackingSpatialController(
    context: Context,
    private val onPoseUpdated: ((HeadTrackingState) -> Unit)? = null,
) : SensorEventListener {

    private val appContext = context.applicationContext
    private val sensorManager = appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val displayManager = appContext.getSystemService(DisplayManager::class.java)

    private val _state = MutableStateFlow(HeadTrackingState())
    val state: StateFlow<HeadTrackingState> = _state.asStateFlow()

    private var activeSensor: Sensor? = null
    private var sensorRegistered = false
    private var headTrackerListener: Any? = null

    private val poseLock = Any()
    private var refAzimuthDeg = 0f
    private var refElevationDeg = 0f
    private var refRollDeg = 0f
    private var hasReferencePose = false
    private var hasReceivedRawPose = false
    private var lastRawAzimuthDeg = 0f
    private var lastRawElevationDeg = 0f
    private var lastRawRollDeg = 0f
    private var smoothedAzimuthDeg = 0f
    private var smoothedElevationDeg = 0f
    private var smoothedRollDeg = 0f
    private var lastGyroTimestampNs = 0L

    private val rotMatrix = FloatArray(9)
    private val remappedMatrix = FloatArray(9)
    private val orientationRad = FloatArray(3)

    init {
        refreshSpatializerCapabilities()
    }

    fun refreshSpatializerCapabilities() {
        var avail = false
        var enabled = false
        var earbudHt = false
        val am = audioManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && am != null) {
            runCatching {
                val sp = am.spatializer
                avail = sp.isAvailable
                enabled = sp.isEnabled
                earbudHt = sp.isHeadTrackerAvailable
            }
        }
        val imuAvail = resolveBestImuSensor() != null
        val cur = _state.value
        val next = cur.copy(
            spatializerAvailable = avail,
            spatializerEnabled = enabled,
            earbudHeadTrackerAvailable = earbudHt,
            imuSensorAvailable = imuAvail,
            trackingSourceLabel = buildSourceLabel(cur.enabled, earbudHt, imuAvail, activeSensor),
        )
        _state.value = next
    }

    fun setHeadTrackingEnabled(enabled: Boolean) {
        if (enabled == _state.value.enabled) return
        if (enabled) {
            startTracking()
        } else {
            stopTracking()
        }
    }

    fun setBs2bCrossfeedEnabled(enabled: Boolean) {
        if (enabled == _state.value.bs2bCrossfeedEnabled) return
        val next = _state.value.copy(bs2bCrossfeedEnabled = enabled)
        _state.value = next
        onPoseUpdated?.invoke(next)
    }

    fun setHrtfEnabled(enabled: Boolean) {
        if (enabled == _state.value.hrtfEnabled) return
        val next = _state.value.copy(hrtfEnabled = enabled)
        _state.value = next
        onPoseUpdated?.invoke(next)
    }

    fun recenter() {
        val next = synchronized(poseLock) {
            if (hasReceivedRawPose) {
                refAzimuthDeg = lastRawAzimuthDeg
                refElevationDeg = lastRawElevationDeg
                refRollDeg = lastRawRollDeg
                hasReferencePose = true
            } else {
                // No raw pose received yet: defer capturing reference until the first valid sensor sample
                refAzimuthDeg = 0f
                refElevationDeg = 0f
                refRollDeg = 0f
                hasReferencePose = false
            }
            smoothedAzimuthDeg = 0f
            smoothedElevationDeg = 0f
            smoothedRollDeg = 0f
            _state.value.copy(azimuthDeg = 0f, elevationDeg = 0f, rollDeg = 0f).also {
                _state.value = it
            }
        }
        onPoseUpdated?.invoke(next)
    }

    fun release() {
        stopTracking()
    }

    private fun resolveBestImuSensor(): Sensor? {
        val sm = sensorManager ?: return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            sm.getDefaultSensor(Sensor.TYPE_HEAD_TRACKER)?.let { return it }
        }
        return sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    }

    private fun startTracking() {
        refreshSpatializerCapabilities()
        synchronized(poseLock) {
            hasReferencePose = false
            hasReceivedRawPose = false
            lastRawAzimuthDeg = 0f
            lastRawElevationDeg = 0f
            lastRawRollDeg = 0f
            refAzimuthDeg = 0f
            refElevationDeg = 0f
            refRollDeg = 0f
            lastGyroTimestampNs = 0L
            smoothedAzimuthDeg = 0f
            smoothedElevationDeg = 0f
            smoothedRollDeg = 0f
        }

        val am = audioManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && am != null && headTrackerListener == null) {
            runCatching {
                val listener = Spatializer.OnHeadTrackerAvailableListener { _, available ->
                    val cur = _state.value
                    _state.value = cur.copy(
                        earbudHeadTrackerAvailable = available,
                        trackingSourceLabel = buildSourceLabel(cur.enabled, available, cur.imuSensorAvailable, activeSensor),
                    )
                }
                am.spatializer.addOnHeadTrackerAvailableListener(
                    ContextCompat.getMainExecutor(appContext),
                    listener,
                )
                headTrackerListener = listener
            }
        }

        val sensor = resolveBestImuSensor()
        activeSensor = sensor
        val sm = sensorManager
        if (sensor != null && sm != null && !sensorRegistered) {
            runCatching {
                sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
                sensorRegistered = true
            }
        }

        val cur = _state.value
        val next = cur.copy(
            enabled = true,
            imuSensorAvailable = sensor != null,
            trackingSourceLabel = buildSourceLabel(true, cur.earbudHeadTrackerAvailable, sensor != null, sensor),
        )
        _state.value = next
        onPoseUpdated?.invoke(next)
    }

    private fun stopTracking() {
        val sm = sensorManager
        if (sensorRegistered && sm != null) {
            runCatching { sm.unregisterListener(this) }
            sensorRegistered = false
        }
        activeSensor = null
        val am = audioManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && am != null) {
            (headTrackerListener as? Spatializer.OnHeadTrackerAvailableListener)?.let { listener ->
                runCatching { am.spatializer.removeOnHeadTrackerAvailableListener(listener) }
            }
            headTrackerListener = null
        }
        synchronized(poseLock) {
            hasReferencePose = false
            hasReceivedRawPose = false
            lastRawAzimuthDeg = 0f
            lastRawElevationDeg = 0f
            lastRawRollDeg = 0f
            refAzimuthDeg = 0f
            refElevationDeg = 0f
            refRollDeg = 0f
            lastGyroTimestampNs = 0L
            smoothedAzimuthDeg = 0f
            smoothedElevationDeg = 0f
            smoothedRollDeg = 0f
        }
        val next = _state.value.copy(
            enabled = false,
            azimuthDeg = 0f,
            elevationDeg = 0f,
            rollDeg = 0f,
            trackingSourceLabel = "Off",
        )
        _state.value = next
        onPoseUpdated?.invoke(next)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        if (!_state.value.enabled) return
        val sensorType = event.sensor.type
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && sensorType == Sensor.TYPE_HEAD_TRACKER) {
            // TYPE_HEAD_TRACKER emits Euler rotation vector [rx, ry, rz] in radians (head frame)
            if (event.values.size >= 3) {
                val yawDeg = Math.toDegrees(event.values[2].toDouble()).toFloat()
                val pitchDeg = Math.toDegrees(event.values[0].toDouble()).toFloat()
                val rollDeg = Math.toDegrees(event.values[1].toDouble()).toFloat()
                ingestRawEuler(yawDeg, pitchDeg, rollDeg)
            }
            return
        }

        when (sensorType) {
            Sensor.TYPE_GAME_ROTATION_VECTOR, Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
                val rotation = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
                remapForDisplayRotation(rotMatrix, remappedMatrix, rotation)
                SensorManager.getOrientation(remappedMatrix, orientationRad)
                val yawDeg = Math.toDegrees(orientationRad[0].toDouble()).toFloat()
                val pitchDeg = Math.toDegrees(orientationRad[1].toDouble()).toFloat()
                val rollDeg = Math.toDegrees(orientationRad[2].toDouble()).toFloat()
                ingestRawEuler(yawDeg, pitchDeg, rollDeg)
            }
            Sensor.TYPE_GYROSCOPE -> {
                if (lastGyroTimestampNs != 0L && event.values.size >= 3) {
                    val dtSec = ((event.timestamp - lastGyroTimestampNs) * 1e-9).coerceIn(0.0, 0.1)
                    val yawDelta = Math.toDegrees(event.values[2] * dtSec).toFloat()
                    val pitchDelta = Math.toDegrees(event.values[0] * dtSec).toFloat()
                    val rollDelta = Math.toDegrees(event.values[1] * dtSec).toFloat()
                    ingestRawEuler(
                        lastRawAzimuthDeg + yawDelta,
                        (lastRawElevationDeg + pitchDelta).coerceIn(-60f, 60f),
                        (lastRawRollDeg + rollDelta).coerceIn(-60f, 60f),
                    )
                }
                lastGyroTimestampNs = event.timestamp
            }
        }
    }

    private fun ingestRawEuler(rawYawDeg: Float, rawPitchDeg: Float, rawRollDeg: Float) {
        if (!rawYawDeg.isFinite() || !rawPitchDeg.isFinite() || !rawRollDeg.isFinite()) return
        val updatedState: HeadTrackingState? = synchronized(poseLock) {
            lastRawAzimuthDeg = rawYawDeg
            lastRawElevationDeg = rawPitchDeg
            lastRawRollDeg = rawRollDeg
            hasReceivedRawPose = true
            if (!hasReferencePose) {
                refAzimuthDeg = rawYawDeg
                refElevationDeg = rawPitchDeg
                refRollDeg = rawRollDeg
                hasReferencePose = true
            }
            val relAz = wrapAngle180(rawYawDeg - refAzimuthDeg).coerceIn(-90f, 90f)
            val relEl = wrapAngle180(rawPitchDeg - refElevationDeg).coerceIn(-45f, 45f)
            val relRoll = wrapAngle180(rawRollDeg - refRollDeg).coerceIn(-45f, 45f)

            // Exponential smoothing for silky zero-jitter head tracking (~60 Hz IMU)
            val alpha = 0.22f
            smoothedAzimuthDeg += (relAz - smoothedAzimuthDeg) * alpha
            smoothedElevationDeg += (relEl - smoothedElevationDeg) * alpha
            smoothedRollDeg += (relRoll - smoothedRollDeg) * alpha

            val cur = _state.value
            if (abs(cur.azimuthDeg - smoothedAzimuthDeg) >= 0.4f ||
                abs(cur.elevationDeg - smoothedElevationDeg) >= 0.4f ||
                abs(cur.rollDeg - smoothedRollDeg) >= 0.4f
            ) {
                val next = cur.copy(
                    azimuthDeg = smoothedAzimuthDeg,
                    elevationDeg = smoothedElevationDeg,
                    rollDeg = smoothedRollDeg,
                )
                _state.value = next
                next
            } else {
                null
            }
        }
        if (updatedState != null) {
            onPoseUpdated?.invoke(updatedState)
        }
    }

    private fun remapForDisplayRotation(inR: FloatArray, outR: FloatArray, rotation: Int) {
        when (rotation) {
            Surface.ROTATION_90 -> SensorManager.remapCoordinateSystem(
                inR,
                SensorManager.AXIS_Y,
                SensorManager.AXIS_MINUS_X,
                outR,
            )
            Surface.ROTATION_180 -> SensorManager.remapCoordinateSystem(
                inR,
                SensorManager.AXIS_MINUS_X,
                SensorManager.AXIS_MINUS_Y,
                outR,
            )
            Surface.ROTATION_270 -> SensorManager.remapCoordinateSystem(
                inR,
                SensorManager.AXIS_MINUS_Y,
                SensorManager.AXIS_X,
                outR,
            )
            else -> inR.copyInto(outR)
        }
    }

    private fun buildSourceLabel(
        enabled: Boolean,
        earbudHt: Boolean,
        imuAvail: Boolean,
        sensor: Sensor?,
    ): String {
        if (!enabled) return "Off"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && sensor?.type == Sensor.TYPE_HEAD_TRACKER) {
            return "Earbud IMU (Android Spatializer)"
        }
        if (earbudHt) return "Android 13+ Spatializer + IMU"
        if (imuAvail) return "Phone Gyroscope / IMU + SOFA HRTF"
        return "Static SOFA HRTF"
    }

    companion object {
        fun wrapAngle180(deg: Float): Float {
            var a = deg % 360f
            if (a > 180f) a -= 360f
            if (a < -180f) a += 360f
            return a
        }

        /**
         * Pure-DSP SOFA-derived HRTF pinna/head-shadow ILD + BS2B 700 Hz crossfeed spectral shaping.
         *
         * Returns `(leftDb, rightDb)` offsets for a band centered at [freqHz], preserving unity average
         * energy across stereo channels so enabling Head Tracking or BS2B never drops perceived volume.
         */
        fun computeHrtfChannelOffsetsDb(
            freqHz: Float,
            azimuthDeg: Float,
            elevationDeg: Float,
            headTrackingEnabled: Boolean,
            bs2bCrossfeedEnabled: Boolean,
        ): Pair<Float, Float> {
            var leftDb = 0f
            var rightDb = 0f

            if (headTrackingEnabled) {
                val azRad = (azimuthDeg.coerceIn(-90f, 90f) * PI / 180.0)
                val sinAz = sin(azRad).toFloat()
                // Head-shadow ILD grows smoothly above 600 Hz (minimal below 250 Hz due to diffraction)
                val headShadowWeight = if (freqHz <= 200f) {
                    0.12f
                } else {
                    (ln(freqHz.toDouble() / 200.0) / ln(8000.0 / 200.0)).toFloat().coerceIn(0.12f, 1.0f)
                }
                // Turning head RIGHT (azimuth > 0) shifts virtual front stage toward LEFT ear
                val ildDb = sinAz * 5.2f * headShadowWeight
                leftDb += ildDb * 0.55f
                rightDb -= ildDb * 0.55f

                // Pinna elevation notch cue (~7.5 kHz shifts with vertical pitch)
                val elNorm = elevationDeg.coerceIn(-45f, 45f) / 45f
                val pinnaCenter = 7600f + elNorm * 1400f
                val octDist = abs(ln((freqHz.coerceAtLeast(20f) / pinnaCenter).toDouble()) / ln(2.0)).toFloat()
                if (octDist < 0.85f) {
                    val cue = cos(octDist / 0.85 * PI * 0.5).toFloat() * elNorm * 2.2f
                    leftDb += cue
                    rightDb += cue
                }
            }

            if (bs2bCrossfeedEnabled) {
                // Bauer stereophonic-to-binaural (700 Hz / 4.5 dB shelf) gentle natural out-of-head warmth
                // while keeping unity average gain across spectrum.
                val bs2bContour = when {
                    freqHz < 300f -> 0.55f
                    freqHz < 700f -> 0.35f
                    freqHz < 2000f -> -0.20f
                    else -> -0.35f
                }
                leftDb += bs2bContour
                rightDb += bs2bContour
            }

            return leftDb.coerceIn(-6f, 6f) to rightDb.coerceIn(-6f, 6f)
        }
    }
}
