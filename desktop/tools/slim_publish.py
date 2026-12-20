#!/usr/bin/env python3
"""电脑包安全瘦身：只删 x64 进程永不加载/调试专用文件，不动功能代码。
删: libvlc/win-x86 整棵(x64 用不上)、libvlc 的 .lib/lua/hrtfs、
    createdump/mscordaccore/mscordbi/DiaSymReader(崩溃转储与调试专用)、.pdb。
保留: 全部 VLC x64 插件(保格式兼容)、ANGLE、.NET 运行时(不裁剪防反射出问题)。
用法: slim_publish.py <publishDir> [...]"""
import os, shutil, sys

def slim(d):
    before = sum(os.path.getsize(os.path.join(r, f))
                 for r, _, fs in os.walk(d) for f in fs)
    removed = []
    def rm(p):
        if os.path.isdir(p):
            removed.append((p, sum(os.path.getsize(os.path.join(r, f))
                                   for r, _, fs in os.walk(p) for f in fs)))
            shutil.rmtree(p)
        elif os.path.exists(p):
            removed.append((p, os.path.getsize(p))); os.remove(p)
    rm(os.path.join(d, "libvlc/win-x86"))
    rm(os.path.join(d, "libvlc/win-x64/lua"))
    rm(os.path.join(d, "libvlc/win-x64/hrtfs"))
    for root, _, fs in os.walk(d):
        for f in fs:
            if f.endswith((".lib", ".pdb")) or f == "createdump.exe" or \
               f.startswith(("mscordaccore", "mscordbi", "Microsoft.DiaSymReader")):
                rm(os.path.join(root, f))
    after = sum(os.path.getsize(os.path.join(r, f))
                for r, _, fs in os.walk(d) for f in fs)
    print(f"{d}: {before/1048576:.1f}MB -> {after/1048576:.1f}MB "
          f"(省 {(before-after)/1048576:.1f}MB, 删 {len(removed)} 项)")

for d in sys.argv[1:]:
    slim(d)
