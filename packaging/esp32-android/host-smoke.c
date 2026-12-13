#include <stdio.h>
#include <gmp.h>
#include <mpfr.h>
#include <mpc.h>

int main(void) {
    mpz_t value;
    mpfr_t real;
    mpc_t complex;
    mpz_init_set_ui(value, 21);
    mpz_mul_ui(value, value, 2);
    mpfr_init2(real, 128);
    mpfr_set_z(real, value, MPFR_RNDN);
    mpc_init2(complex, 128);
    mpc_set_fr(complex, real, MPC_RNDNN);
    int ok = mpfr_cmp_ui(mpc_realref(complex), 42) == 0;
    printf("Android Bionic ARM64 host libraries: %s\n", ok ? "PASS (42)" : "FAIL");
    mpc_clear(complex);
    mpfr_clear(real);
    mpz_clear(value);
    return ok ? 0 : 1;
}
