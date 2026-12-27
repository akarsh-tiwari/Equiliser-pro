#include "CEquiliserAtomics.h"

#include <string.h>

#ifdef __APPLE__
#include <os/workgroup.h>

_Static_assert(
    sizeof(EqWorkgroupToken) >= sizeof(os_workgroup_join_token_s),
    "EqWorkgroupToken storage must be >= sizeof(os_workgroup_join_token_s)"
);
_Static_assert(
    _Alignof(EqWorkgroupToken) >= _Alignof(os_workgroup_join_token_s),
    "EqWorkgroupToken alignment must be >= _Alignof(os_workgroup_join_token_s)"
);

int32_t eq_workgroup_join(void *wg, EqWorkgroupToken *token) {
    if (wg == NULL || token == NULL) {
        return -1;
    }
    memset(&token->opaque[0], 0, sizeof(token->opaque));
    return (int32_t)os_workgroup_join(
        (os_workgroup_t)wg,
        (os_workgroup_join_token_t)(void *)&token->opaque[0]
    );
}

void eq_workgroup_leave(void *wg, EqWorkgroupToken *token) {
    if (wg == NULL || token == NULL) {
        return;
    }
    os_workgroup_leave(
        (os_workgroup_t)wg,
        (os_workgroup_join_token_t)(void *)&token->opaque[0]
    );
}
#else
int32_t eq_workgroup_join(void *wg, EqWorkgroupToken *token) {
    (void)wg;
    (void)token;
    return -1;
}

void eq_workgroup_leave(void *wg, EqWorkgroupToken *token) {
    (void)wg;
    (void)token;
}
#endif

uint32_t eq_atomics_abi_version(void) {
    return 1u;
}
