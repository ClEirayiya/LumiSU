#ifndef __CSU_H_KLOG
#define __CSU_H_KLOG

#include <linux/printk.h>

#ifdef pr_fmt
#undef pr_fmt
#define pr_fmt(fmt) "ClaudSU: " fmt
#endif

#endif
