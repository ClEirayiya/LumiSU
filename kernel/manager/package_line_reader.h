/* SPDX-License-Identifier: GPL-2.0 */
#ifndef CSU_PACKAGE_LINE_READER_H
#define CSU_PACKAGE_LINE_READER_H

#include <linux/errno.h>
#include <linux/fs.h>
#include <linux/string.h>
#include <linux/types.h>

/* Package notifications are event-driven. Buffer reads only for that event;
 * never add a polling timer, cache a security decision or skip UID validation. */
#define CSU_PACKAGES_READ_SIZE 1024
struct csu_package_reader {
    char input[CSU_PACKAGES_READ_SIZE];
    size_t cursor;
    size_t available;
    loff_t position;
};

/* Read one newline-terminated line's bounded prefix and consume its entire
 * remainder. A truncated final line rejects the snapshot rather than pruning
 * against incomplete package data.
 * Returns 1 (line), 0 (EOF) or a negative errno. Callers must not prune using a
 * partial snapshot on read/allocation/parse failure. */
static int csu_next_package_line(struct csu_package_reader *reader, struct file *fp,
                                char *prefix, size_t capacity)
{
    size_t used = 0;
    if (!capacity)
        return -EINVAL;
    for (;;) {
        char value;
        if (reader->cursor == reader->available) {
            ssize_t count = kernel_read(fp, reader->input, sizeof(reader->input), &reader->position);
            if (count < 0)
                return count;
            if (!count)
                return used ? -EINVAL : 0;
            reader->cursor = 0;
            reader->available = count;
        }
        value = reader->input[reader->cursor++];
        if (value == '\n') {
            prefix[used] = '\0';
            return 1;
        }
        if (used < capacity - 1)
            prefix[used++] = value;
    }
}
#endif
