#ifndef CEQUILISER_ATOMICS_H
#define CEQUILISER_ATOMICS_H

#include <stdbool.h>
#include <stdint.h>
#include <stdatomic.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct {
    _Atomic uint64_t value;
} EqAtomicUInt64;

typedef struct {
    _Atomic uint32_t value;
} EqAtomicUInt32;

static inline void eq_atomic_u64_init(EqAtomicUInt64 *a, uint64_t v) {
    atomic_init(&a->value, v);
}

static inline uint64_t eq_atomic_u64_load_acquire(EqAtomicUInt64 *a) {
    return atomic_load_explicit(&a->value, memory_order_acquire);
}

static inline uint64_t eq_atomic_u64_load_relaxed(EqAtomicUInt64 *a) {
    return atomic_load_explicit(&a->value, memory_order_relaxed);
}

static inline void eq_atomic_u64_store_release(EqAtomicUInt64 *a, uint64_t v) {
    atomic_store_explicit(&a->value, v, memory_order_release);
}

static inline void eq_atomic_u32_init(EqAtomicUInt32 *a, uint32_t v) {
    atomic_init(&a->value, v);
}

static inline uint32_t eq_atomic_u32_load_acquire(EqAtomicUInt32 *a) {
    return atomic_load_explicit(&a->value, memory_order_acquire);
}

static inline void eq_atomic_u32_store_release(EqAtomicUInt32 *a, uint32_t v) {
    atomic_store_explicit(&a->value, v, memory_order_release);
}

typedef struct {
    uint64_t opaque[12];
} EqWorkgroupToken;

int32_t eq_workgroup_join(void *wg, EqWorkgroupToken *token);
void eq_workgroup_leave(void *wg, EqWorkgroupToken *token);

uint32_t eq_atomics_abi_version(void);

#ifdef __cplusplus
}
#endif

#endif
