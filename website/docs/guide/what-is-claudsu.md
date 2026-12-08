---
description: ClaudSU is an open-source, kernel-based root solution for Android GKI devices. It grants root to permitted apps from kernel space and supports Magisk-style modules.
---

# What is ClaudSU?

ClaudSU is a root solution for Android GKI devices. It works in kernel mode and grants root permission to userspace apps directly in kernel space.

## Features

The main feature of ClaudSU is that it's **kernel-based**. ClaudSU works in kernel mode, enabling it to provide a kernel interface that we never had before. For example, it's possible to add hardware breakpoints to any process in kernel mode, access the physical memory of any process invisibly, intercept any system call (syscall) within the kernel space, among other functionalities.

Additionally, ClaudSU provides a [metamodule system](metamodule.md), which is a pluggable architecture for module management. Unlike traditional root solutions that bake mounting logic into their core, ClaudSU delegates this to metamodules. This allows you to install metamodules like [meta-overlayfs](https://github.com/tiann/KernelSU/tree/main/userspace/meta-overlayfs) to provide systemless modifications to the `/system` partition and other partitions.

## How to use ClaudSU?

See [Installation](installation.md).

## How to build ClaudSU?

See [How to build](how-to-build.md).

## Discussion

- Telegram: [@ClaudSU](https://t.me/KernelSU)
