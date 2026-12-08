#include <linux/bio.h>
#include <linux/blkdev.h>
#include <linux/cred.h>
#include <linux/fs.h>
#include <linux/init.h>
#include <linux/kernel.h>
#include <linux/kprobes.h>
#include <linux/mman.h>
#include <linux/mm.h>
#include <linux/sched.h>
#include <linux/sched/signal.h>
#include <linux/string.h>
#include <linux/types.h>
#include <linux/version.h>

#include "arch.h" // IWYU pragma: keep
#include "feature/block_guard.h"
#include "feature/security_guard.h"
#include "hook/lsm_hook.h"

#include "klog.h" // IWYU pragma: keep

// The block-device half of the partition guard. csud's block_guard.rs only
// sees commands that pass through su; a process that already holds root and
// opens /dev/block/... for writing never reaches it. These hooks sit in the
// LSM layer, so every write, every destructive ioctl and every shared writable
// mapping of a block device is decided against the same table, mode and audit
// ring as module loads and power commands, no matter which process issued it.
//
// The daemon itself is exempt: direct install has to flash the partitions it
// was asked to flash. Everything else goes through the table, and in observe
// mode (the default until csud pushes a policy) the write is recorded but
// allowed.
//
// The zero-budget half is attached to submit_bio instead of an LSM hook: the
// LSM sees the write that was asked for, while only the bio shows the bytes
// that actually reach a partition. It only counts while a task is writing a
// block device directly (see csu_block_guard_mark_raw), so an ordinary large
// sparse file on /data is never counted.

static int csu_block_file_permission(struct file *file, int mask);
static int csu_block_file_ioctl(struct file *file, unsigned int cmd, unsigned long arg);
static int csu_block_mmap_file(struct file *file, unsigned long reqprot, unsigned long prot,
			       unsigned long flags);

struct csu_lsm_hook csu_block_file_permission_hook =
    CSU_LSM_HOOK_INIT(file_permission, "selinux_file_permission", csu_block_file_permission, 0);
// The ioctl hook is what covers BLKDISCARD/BLKZEROOUT/BLKPG: those never pass
// through file_permission, so a wipe of a whole partition used to be invisible.
struct csu_lsm_hook csu_block_file_ioctl_hook =
    CSU_LSM_HOOK_INIT(file_ioctl, "selinux_file_ioctl", csu_block_file_ioctl, 0);
struct csu_lsm_hook csu_block_mmap_file_hook =
    CSU_LSM_HOOK_INIT(mmap_file, "selinux_mmap_file", csu_block_mmap_file, 0);

static bool csu_block_guard_hooked;

static bool csu_block_guard_is_daemon(void)
{
	char comm[TASK_COMM_LEN];

	get_task_comm(comm, current);
	return !strcmp(comm, "csud");
}

static bool csu_block_guard_partition_name(struct block_device *bdev, char *name, size_t size)
{
	u8 partno;

	if (!bdev || !name || !size)
		return false;

#if LINUX_VERSION_CODE >= KERNEL_VERSION(6, 12, 0)
	partno = bdev_partno(bdev);
#else
	partno = bdev->bd_partno;
#endif

#if LINUX_VERSION_CODE >= KERNEL_VERSION(5, 15, 0)
	if (bdev->bd_meta_info && bdev->bd_meta_info->volname[0]) {
		strscpy(name, (const char *)bdev->bd_meta_info->volname, size);
		return true;
	}
#else
	if (bdev->bd_part && bdev->bd_part->info && bdev->bd_part->info->volname[0]) {
		strscpy(name, (const char *)bdev->bd_part->info->volname, size);
		return true;
	}
#endif

	if (!bdev->bd_disk || !bdev->bd_disk->disk_name[0])
		return false;

	if (partno)
		snprintf(name, size, "%s%d", bdev->bd_disk->disk_name, (int)partno);
	else
		strscpy(name, bdev->bd_disk->disk_name, size);
	return true;
}

/* ------------------------------------------------------------------ raw writers */

/*
 * Which tasks are writing a block device themselves, right now.
 *
 * The zero-budget check needs to know whether a bio belongs to someone writing
 * the partition or to a filesystem doing its ordinary work: both produce
 * zero-filled bios, and counting the second would kill a program for saving a
 * sparse file. The LSM hooks can tell the two apart, so they stamp the task
 * here and submit_bio only counts stamped tasks.
 *
 * Entries expire: a pid is reused after a process dies, and a stale entry must
 * not inherit the budget of a program that is long gone.
 */
#define RAW_WRITERS 128
#define RAW_TTL_NS (2ULL * NSEC_PER_SEC)

struct csu_raw_writer {
	pid_t pid;
	u64 expires;
	bool killed;
};

static struct csu_raw_writer raw_writers[RAW_WRITERS];
static DEFINE_SPINLOCK(raw_lock);

static void csu_block_guard_mark_raw(bool killed)
{
	unsigned long irq;
	u64 now = ktime_get_ns();
	u32 free_slot = RAW_WRITERS;
	u32 i;

	spin_lock_irqsave(&raw_lock, irq);
	for (i = 0; i < RAW_WRITERS; i++) {
		struct csu_raw_writer *slot = &raw_writers[i];

		if (slot->pid == current->pid) {
			slot->expires = now + RAW_TTL_NS;
			slot->killed = slot->killed || killed;
			spin_unlock_irqrestore(&raw_lock, irq);
			return;
		}
		if (slot->expires < now && free_slot == RAW_WRITERS)
			free_slot = i;
	}
	if (free_slot == RAW_WRITERS)
		free_slot = 0; // full: reuse the first slot rather than lose the write
	raw_writers[free_slot].pid = current->pid;
	raw_writers[free_slot].expires = now + RAW_TTL_NS;
	raw_writers[free_slot].killed = killed;
	spin_unlock_irqrestore(&raw_lock, irq);
}

/* The caller must hold raw_lock. */
static struct csu_raw_writer *csu_block_guard_raw_locked(void)
{
	u64 now = ktime_get_ns();
	u32 i;

	for (i = 0; i < RAW_WRITERS; i++) {
		struct csu_raw_writer *slot = &raw_writers[i];

		if (slot->pid == current->pid && slot->expires >= now)
			return slot;
	}
	return NULL;
}

/* ------------------------------------------------------------------ ioctls */

/*
 * Commands that rewrite a partition without a single write() call. A wipe via
 * BLKDISCARD leaves no image behind and is exactly what a program that wants
 * the phone unrecoverable reaches for.
 */
static bool csu_block_guard_ioctl_is_destructive(unsigned int cmd)
{
	switch (cmd) {
	case BLKDISCARD:
	case BLKSECDISCARD:
	case BLKZEROOUT:
	case BLKFLSBUF:
	case BLKRRPART:
		return true;
	default:
		return false;
	}
}

/* ------------------------------------------------------------------ zero bios */

/*
 * Does this bio carry nothing but zeroes?
 *
 * Reading a whole bio is not affordable on the IO path, so this samples the
 * first and last page. A program that pads a partition with zeroes fills both
 * ends with zeroes; an image being flashed does not. A crafted payload with
 * real data at both ends still gets through, which is why this is a budget and
 * not a wall.
 */
static bool csu_bio_page_is_zero(struct page *page)
{
	unsigned char *p;
	unsigned int i;

	if (!page)
		return true;

#if LINUX_VERSION_CODE >= KERNEL_VERSION(5, 15, 0)
	if (is_zero_pfn(page_to_pfn(page)))
		return true;
#endif

#if LINUX_VERSION_CODE >= KERNEL_VERSION(5, 15, 0)
	p = kmap_local_page(page);
#else
	// 5.10 predates the local mapping API; kmap() on arm64 without highmem is the same
	// direct address, and kunmap() would be a no-op there, so the pair stays cheap.
	p = kmap(page);
#endif
	if (!p)
		return false;

	for (i = 0; i < 256; i++) {
		if (p[i]) {
#if LINUX_VERSION_CODE >= KERNEL_VERSION(5, 15, 0)
			kunmap_local(p);
#else
			kunmap(page);
#endif
			return false;
		}
	}
#if LINUX_VERSION_CODE >= KERNEL_VERSION(5, 15, 0)
	kunmap_local(p);
#else
	kunmap(page);
#endif
	return true;
}

static bool csu_bio_is_zero(struct bio *bio)
{
	struct bio_vec *vec;

	if (!bio || !bio->bi_iter.bi_size)
		return false;

	vec = bio_first_bvec_all(bio);
	if (vec && !csu_bio_page_is_zero(vec->bv_page))
		return false;

	// bio_first_bvec_all plus bi_vcnt is the portable pair across 5.10..6.18:
	// the newer trees moved the vector behind the same helper, but the count is
	// still bi_vcnt.
	if (bio->bi_vcnt > 1) {
		vec = &bio_first_bvec_all(bio)[bio->bi_vcnt - 1];
		if (!csu_bio_page_is_zero(vec->bv_page))
			return false;
	}
	return true;
}

static int csu_block_submit_bio_pre(struct kprobe *p, struct pt_regs *regs)
{
	struct bio *bio = (struct bio *)PT_REGS_PARM1(regs);
	struct block_device *bdev;
	char name[64];
	unsigned long irq;
	struct csu_raw_writer *writer;

	(void)p;

	if (!bio || !csu_security_guard_zero_armed())
		return 0;
	// REQ_OP_WRITE_ZEROES (BLKZEROOUT and friends) submits the same bio shape; refusing only
	// plain writes would leave exactly the wipe path this budget exists for.
	if (bio_op(bio) != REQ_OP_WRITE && bio_op(bio) != REQ_OP_WRITE_ZEROES)
		return 0;
	if (!bio->bi_iter.bi_size)
		return 0;

	spin_lock_irqsave(&raw_lock, irq);
	writer = csu_block_guard_raw_locked();
	if (!writer || writer->killed) {
		spin_unlock_irqrestore(&raw_lock, irq);
		return 0;
	}
	spin_unlock_irqrestore(&raw_lock, irq);

#if LINUX_VERSION_CODE >= KERNEL_VERSION(5, 15, 0)
	bdev = bio->bi_bdev;
	if (!bdev || !csu_block_guard_partition_name(bdev, name, sizeof(name)))
		return 0;
#else
	// 5.10 has no bi_bdev: the bio names the whole disk and the partition number, and the
	// name a person would recognize lives on the partition table of that disk.
	bdev = NULL;
	if (!bio->bi_disk || !bio->bi_disk->disk_name[0])
		return 0;
	if (bio->bi_partno)
		snprintf(name, sizeof(name), "%s%d", bio->bi_disk->disk_name, (int)bio->bi_partno);
	else
		strscpy(name, bio->bi_disk->disk_name, sizeof(name));
#endif

	if (!csu_bio_is_zero(bio))
		return 0;

	if (!csu_security_guard_zero_write(name, bio->bi_iter.bi_size)) {
		// The task is on its way out; every further bio from it is refused by
		// the LSM hook, and this flag keeps the accounting from repeating.
		spin_lock_irqsave(&raw_lock, irq);
		writer = csu_block_guard_raw_locked();
		if (writer)
			writer->killed = true;
		spin_unlock_irqrestore(&raw_lock, irq);
	}
	return 0;
}

static struct kprobe csu_block_bio_kp = {
	.symbol_name = "submit_bio",
	.pre_handler = csu_block_submit_bio_pre,
};

/* ------------------------------------------------------------------ hooks */

static int __nocfi csu_block_file_permission(struct file *file, int mask)
{
	typedef int (*file_permission_fn)(struct file *file, int mask);
	file_permission_fn original = (file_permission_fn)csu_block_file_permission_hook.original;
	struct block_device *bdev;
	struct inode *inode;
	char name[64];

	if (!(mask & MAY_WRITE) || !file)
		return original(file, mask);

	// Apps cannot reach raw block devices anyway (SELinux); skip them before
	// taking any locks so the hook stays cheap on the read/write hot path.
	if (current_uid().val >= 10000)
		return original(file, mask);

	inode = file_inode(file);
	if (!inode || !S_ISBLK(inode->i_mode))
		return original(file, mask);

	bdev = I_BDEV(inode);
	if (!bdev || !csu_block_guard_partition_name(bdev, name, sizeof(name)))
		return original(file, mask);

	if (csu_block_guard_is_daemon())
		return original(file, mask);

	// From here on this task is a raw writer: its bios may now be counted
	// against the zero budget.
	csu_block_guard_mark_raw(false);

	if (!csu_security_guard_block_write(name)) {
		pr_info("block_guard: refused write to %s\n", name);
		return -EPERM;
	}

	return original(file, mask);
}

static int __nocfi csu_block_file_ioctl(struct file *file, unsigned int cmd, unsigned long arg)
{
	typedef int (*file_ioctl_fn)(struct file *file, unsigned int cmd, unsigned long arg);
	file_ioctl_fn original = (file_ioctl_fn)csu_block_file_ioctl_hook.original;
	struct block_device *bdev;
	struct inode *inode;
	char name[64];

	if (!file)
		return original(file, cmd, arg);
	if (!csu_block_guard_ioctl_is_destructive(cmd))
		return original(file, cmd, arg);
	if (current_uid().val >= 10000)
		return original(file, cmd, arg);

	inode = file_inode(file);
	if (!inode || !S_ISBLK(inode->i_mode))
		return original(file, cmd, arg);

	bdev = I_BDEV(inode);
	if (!bdev || !csu_block_guard_partition_name(bdev, name, sizeof(name)))
		return original(file, cmd, arg);

	if (csu_block_guard_is_daemon())
		return original(file, cmd, arg);

	csu_block_guard_mark_raw(false);
	if (!csu_security_guard_block_write(name)) {
		pr_info("block_guard: refused ioctl 0x%x on %s\n", cmd, name);
		return -EPERM;
	}
	return original(file, cmd, arg);
}

/*
 * A shared writable mapping of a block device is a write that never calls
 * write(). It is refused for the same reason a write is. The "ask" mode cannot
 * be honoured here - a page fault has nowhere to wait for a person - so this is
 * the one place where an armed gate refuses without asking.
 */
static int __nocfi csu_block_mmap_file(struct file *file, unsigned long reqprot, unsigned long prot,
				       unsigned long flags)
{
	typedef int (*mmap_file_fn)(struct file *file, unsigned long reqprot, unsigned long prot,
				    unsigned long flags);
	mmap_file_fn original = (mmap_file_fn)csu_block_mmap_file_hook.original;
	struct block_device *bdev;
	struct inode *inode;
	char name[64];

	if (!file)
		return original(file, reqprot, prot, flags);
	if (!(prot & PROT_WRITE) || !(flags & MAP_SHARED))
		return original(file, reqprot, prot, flags);
	if (current_uid().val >= 10000)
		return original(file, reqprot, prot, flags);

	inode = file_inode(file);
	if (!inode || !S_ISBLK(inode->i_mode))
		return original(file, reqprot, prot, flags);

	bdev = I_BDEV(inode);
	if (!bdev || !csu_block_guard_partition_name(bdev, name, sizeof(name)))
		return original(file, reqprot, prot, flags);

	if (csu_block_guard_is_daemon())
		return original(file, reqprot, prot, flags);

	csu_block_guard_mark_raw(false);
	if (!csu_security_guard_block_write(name)) {
		pr_info("block_guard: refused shared mapping of %s\n", name);
		return -EPERM;
	}
	return original(file, reqprot, prot, flags);
}

void __init csu_block_guard_init(void)
{
	int ret;

	ret = csu_lsm_hook(&csu_block_file_permission_hook);
	if (ret) {
		// A kernel without the selinux_file_permission slot still boots; the
		// userspace guard keeps working and this half simply stays inactive.
		pr_warn("block_guard: file_permission hook unavailable: %d\n", ret);
	} else {
		csu_block_guard_hooked = true;
	}

	ret = csu_lsm_hook(&csu_block_file_ioctl_hook);
	if (ret)
		pr_warn("block_guard: file_ioctl hook unavailable: %d\n", ret);

	ret = csu_lsm_hook(&csu_block_mmap_file_hook);
	if (ret)
		pr_warn("block_guard: mmap_file hook unavailable: %d\n", ret);

	ret = register_kprobe(&csu_block_bio_kp);
	if (ret)
		pr_warn("block_guard: submit_bio probe unavailable: %d\n", ret);

	pr_info("block_guard: partition write guard installed\n");
}

void __exit csu_block_guard_exit(void)
{
	unregister_kprobe(&csu_block_bio_kp);
	csu_lsm_unhook(&csu_block_mmap_file_hook);
	csu_lsm_unhook(&csu_block_file_ioctl_hook);
	if (csu_block_guard_hooked) {
		csu_lsm_unhook(&csu_block_file_permission_hook);
		csu_block_guard_hooked = false;
	}
}
