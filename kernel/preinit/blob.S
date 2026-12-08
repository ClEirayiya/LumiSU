/* SPDX-License-Identifier: GPL-2.0-only */
/*
 * Embed the preinit runner. It is only needed until csu_preinit_init() copies
 * it into shmem, so keep it in an init section that is freed after load.
 */
	.section .init.rodata, "a"
	.balign 16
	.global csu_preinit_runner_start
csu_preinit_runner_start:
	.incbin CSU_PREINIT_RUNNER_BIN
	.global csu_preinit_runner_end
csu_preinit_runner_end:
