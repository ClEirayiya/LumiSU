#ifndef __CSU_H_SULOG
#define __CSU_H_SULOG

#include <linux/types.h>

bool csu_sulog_is_enabled(void);
void csu_sulog_init(void);
void csu_sulog_exit(void);

#endif
