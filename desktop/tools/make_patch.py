#!/usr/bin/env python3
"""电脑版差分包生成：只打包改动文件 + 全文件清单 manifest。

用法:
  make_patch.py <channel Desktop|Winlator> <toVersion> <newDir> <outDir> <fromVersion:oldDir> [...]
输出到 outDir:
  KLMusic-<channel>-<to>.manifest.zip (内含 manifest.json)
  KLMusic-<channel>-patch-<from>-to-<to>.zip   (每个旧版一个)
客户端 1.0.12+ 按清单找当前版本的 patch，只下改动文件，逐文件验 sha256，
失败回退整包。整包 zip 仍照常打，manifest 与整包同名并排上传 /apk/。
"""
import hashlib, json, os, sys, zipfile

def manifest(d):
    m = {}
    for root, _, fs in os.walk(d):
        for f in fs:
            p = os.path.join(root, f)
            rel = os.path.relpath(p, d).replace(os.sep, "/")
            h = hashlib.sha256()
            with open(p, "rb") as fh:
                for chunk in iter(lambda: fh.read(1 << 20), b""):
                    h.update(chunk)
            m[rel] = {"path": rel, "size": os.path.getsize(p), "sha256": h.hexdigest()}
    return m

def main():
    channel, to_ver, new_dir, out_dir = sys.argv[1:5]
    os.makedirs(out_dir, exist_ok=True)
    new = manifest(new_dir)
    patches = []
    for spec in sys.argv[5:]:
        from_ver, old_dir = spec.split(":", 1)
        old = manifest(old_dir)
        changed = sorted(k for k in new if k not in old or old[k]["sha256"] != new[k]["sha256"])
        deleted = sorted(k for k in old if k not in new)
        patch_name = f"KLMusic-{channel}-patch-{from_ver}-to-{to_ver}.zip"
        patch_path = os.path.join(out_dir, patch_name)
        with zipfile.ZipFile(patch_path, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
            for rel in changed:
                info = zipfile.ZipInfo(rel, date_time=(2026, 1, 1, 0, 0, 0))
                info.compress_type = zipfile.ZIP_DEFLATED
                info.external_attr = 0o644 << 16
                z.writestr(info, open(os.path.join(new_dir, rel), "rb").read())
            info = zipfile.ZipInfo("patch.json", date_time=(2026, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            z.writestr(info, json.dumps(
                {"channel": channel, "from": from_ver, "to": to_ver,
                 "changed": changed, "deleted": deleted}, ensure_ascii=False, indent=1))
        patches.append({
            "from": from_ver, "to": to_ver,
            "url": f"/apk/{patch_name}",
            "size": os.path.getsize(patch_path),
            "sha256": hashlib.sha256(open(patch_path, "rb").read()).hexdigest(),
            "changed": changed, "deleted": deleted,
        })
        print(f"{patch_name}: {patches[-1]['size']} bytes, changed={len(changed)} deleted={len(deleted)}")
    doc = {"channel": channel, "version": to_ver,
           "files": [new[k] for k in sorted(new)], "patches": patches}
    mp = os.path.join(out_dir, f"KLMusic-{channel}-{to_ver}.manifest.zip")
    with zipfile.ZipFile(mp, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        info = zipfile.ZipInfo("manifest.json", date_time=(2026, 1, 1, 0, 0, 0))
        info.compress_type = zipfile.ZIP_DEFLATED
        z.writestr(info, json.dumps(doc, ensure_ascii=False, indent=1))
    print(f"{os.path.basename(mp)}: {os.path.getsize(mp)} bytes, files={len(new)}")

if __name__ == "__main__":
    main()
