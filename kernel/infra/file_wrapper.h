#ifndef CSU_FILE_WRAPPER_H
#define CSU_FILE_WRAPPER_H

#include <linux/file.h>
#include <linux/fs.h>

int csu_install_file_wrapper(int fd);
void csu_file_wrapper_init(void);

#endif // CSU_FILE_WRAPPER_H
