#!/usr/bin/env python3
"""Patch the binary AndroidManifest.xml of the official LocalAiNotif APK in place.

Manifest facts change (versionCode, versionName, allowBackup), new unexported <activity>
elements (API, idle batching and digest settings pages), a signature INTERNAL_BROADCAST
permission with its uses-permission entries, and SCHEDULE_EXACT_ALARM. resources.arsc and
res/ are untouched, so no aapt2 is required on this ARM64 host.

Usage: patch-axml.py <in.apk> <out.apk>
"""
import os
import struct
import sys
import zipfile

AXML_MAGIC = 0x0003
RES_XML_TYPE = 0x0003
RES_STRING_POOL_TYPE = 0x0001
RES_XML_RESOURCE_MAP_TYPE = 0x0180
RES_XML_START_ELEMENT_TYPE = 0x0102
RES_XML_END_ELEMENT_TYPE = 0x0103

TYPE_STRING = 0x03
TYPE_INT_DEC = 0x10
TYPE_INT_BOOLEAN = 0x12

NEW_VERSION_CODE = 73
NEW_VERSION_NAME = "2.8.5-privacy-beta1"
if os.environ.get("AXML_DEBUG") == "1":
    NEW_VERSION_NAME += "-debug"
NEW_ACTIVITY_NAME = ".ApiSettingsActivity"
# The build reuses the official resources.arsc byte-for-byte (no aapt2 on this host), so
# @string/app_name still resolves to the upstream label. Write the new name as a literal.
NEW_LABEL = "HyperDigest"
# The build reuses the paid-for official resources.arsc, so every manifest string that names the
# upstream package has to be rewritten here rather than regenerated.
OLD_PACKAGE = "io.github.internetbugs.localainotif"
NEW_PACKAGE = "io.github.an8andex.hyperdigest"
LABEL_ELEMENTS = ("application", "activity", "activity-alias")
NEW_PERMISSION_NAME = NEW_PACKAGE + ".permission.INTERNAL_BROADCAST"
# Android's BasePermission protectionLevel flag for "signature".
PROTECTION_SIGNATURE = 2
NEW_USES_PERMISSIONS = (
    "android.permission.SCHEDULE_EXACT_ALARM",
    NEW_PERMISSION_NAME,
)


def parse_pool(data, off):
    _, header_size, size = struct.unpack_from("<HHI", data, off)
    count, style_count, flags, strings_start, styles_start = struct.unpack_from(
        "<IIIII", data, off + 8)
    offsets = struct.unpack_from("<%dI" % count, data, off + header_size)
    utf8 = bool(flags & 0x100)
    strings = []
    for rel in offsets:
        pos = off + strings_start + rel
        if utf8:
            n = data[pos]
            pos += 2 if n & 0x80 else 1
            chars = data[pos:pos + n]
            strings.append(chars.decode("utf-8"))
        else:
            n = struct.unpack_from("<H", data, pos)[0]
            pos += 2
            if n & 0x8000:
                n = ((n & 0x7FFF) << 16) | struct.unpack_from("<H", data, pos)[0]
                pos += 2
            strings.append(data[pos:pos + n * 2].decode("utf-16-le"))
    return {"off": off, "header_size": header_size, "size": size, "style_count": style_count,
            "flags": flags, "utf8": utf8, "strings": strings, "styles_start": styles_start,
            "styles_end": off + size}


def build_pool(strings, utf8=False, style_count=0, styles=b""):
    offsets, body = [], bytearray()
    for s in strings:
        offsets.append(len(body))
        raw = s.encode("utf-16-le")
        body += struct.pack("<H", len(raw) // 2) + raw + b"\x00\x00"
    if len(body) % 4:
        body += b"\x00" * (4 - len(body) % 4)
    header_size = 28
    strings_start = header_size + 4 * (len(strings) + style_count)
    size = strings_start + len(body) + len(styles)
    out = struct.pack("<HHI", RES_STRING_POOL_TYPE, header_size, size)
    out += struct.pack("<IIIII", len(strings), style_count, 0, strings_start,
                       size - len(styles) if style_count else 0)
    out += struct.pack("<%dI" % len(strings), *offsets)
    if style_count:
        out += struct.pack("<%dI" % style_count, *([0] * style_count))
    return out + body + styles


def walk_nodes(data, off, end):
    while off < end:
        chunk_type, header_size, size = struct.unpack_from("<HHI", data, off)
        yield off, chunk_type, header_size, size
        off += size


def parse_start_element(data, off, header_size):
    ext = off + header_size
    ns, name, attr_start, attr_size, attr_count, id_idx, cls_idx, style_idx = struct.unpack_from(
        "<IIHHHHHH", data, ext)
    attrs = []
    for i in range(attr_count):
        a = ext + attr_start + i * attr_size
        ans, aname, raw, vtype, vdata = struct.unpack_from("<IIIBH", data, a)
        value_size, res0, dtype, vdata_full = struct.unpack_from("<HBBI", data, a + 12)
        attrs.append({"pos": a, "ns": ans, "name": aname, "raw": raw, "type": dtype,
                      "data": vdata_full})
    return {"pos": off, "ns": ns, "name": name, "ext": ext, "attr_start": attr_start,
            "attr_size": attr_size, "attr_count": attr_count, "attrs": attrs, "size": None}


def main():
    src, dst = sys.argv[1], sys.argv[2]
    zin = zipfile.ZipFile(src)
    data = bytearray(zin.read("AndroidManifest.xml"))

    magic, header_size, total = struct.unpack_from("<HHI", data, 0)
    if magic != AXML_MAGIC:
        raise SystemExit("not a binary AXML manifest")

    pool = parse_pool(data, 8)
    strings = list(pool["strings"])

    # Rewrite the package identity: the package attribute, provider authorities and any other
    # fully qualified reference. Relative class names (".MainActivity") stay untouched.
    for index, value in enumerate(strings):
        if value == OLD_PACKAGE or value.startswith(OLD_PACKAGE + "."):
            strings[index] = NEW_PACKAGE + value[len(OLD_PACKAGE):]

    def intern(value):
        if value in strings:
            return strings.index(value)
        strings.append(value)
        return len(strings) - 1

    ns_android = strings.index("http://schemas.android.com/apk/res/android")
    idx_name = strings.index("name")
    idx_exported = strings.index("exported")
    idx_version_code = strings.index("versionCode")
    idx_version_name = strings.index("versionName")
    idx_allow_backup = strings.index("allowBackup")
    idx_new_version_name = intern(NEW_VERSION_NAME)
    idx_activity = intern(NEW_ACTIVITY_NAME)
    idx_idle_activity = intern(".IdleScheduleActivity")
    idx_digest_activity = intern(".DigestSettingsActivity")
    idx_digest_history_activity = intern(".DigestHistoryActivity")
    idx_new_label = intern(NEW_LABEL)
    idx_permission_element = intern("permission")
    idx_uses_permission_element = intern("uses-permission")
    idx_protection_level = intern("protectionLevel")
    idx_new_permission_name = intern(NEW_PERMISSION_NAME)
    idx_new_uses_permissions = [intern(name) for name in NEW_USES_PERMISSIONS]

    # Resource map tells us which attribute-name strings carry android: ids.
    resmap = []
    resmap_chunk_size = 0
    for off, ctype, hsz, size in walk_nodes(data, 8 + pool["size"], total):
        if ctype == RES_XML_RESOURCE_MAP_TYPE:
            resmap = list(struct.unpack_from("<%dI" % ((size - hsz) // 4), data, off + hsz))
            resmap_chunk_size = size
            break

    def android_id(attr):
        hdr = attr["name"] - 0  # attribute names index into the same pool
        return resmap[hdr] if hdr < len(resmap) else 0

    ID_VERSION_CODE = 0x0101021b
    ID_VERSION_NAME = 0x0101021c
    ID_ALLOW_BACKUP = 0x01010280
    ID_PROTECTION_LEVEL = 0x01010009
    if len(resmap) <= idx_protection_level:
        resmap.extend([0] * (idx_protection_level + 1 - len(resmap)))
    resmap[idx_protection_level] = ID_PROTECTION_LEVEL

    nodes = list(walk_nodes(data, 8 + pool["size"], total))
    depth = 0
    app_start_pos = None
    app_end_pos = None
    app_depth = None

    for off, ctype, hsz, size in nodes:
        if ctype == RES_XML_START_ELEMENT_TYPE:
            element = parse_start_element(data, off, hsz)
            name = strings[element["name"]]
            if name == "manifest":
                for a in element["attrs"]:
                    aid = android_id(a)
                    if aid == ID_VERSION_CODE:
                        struct.pack_into("<I", data, a["pos"] + 8, 0xFFFFFFFF)
                        struct.pack_into("<I", data, a["pos"] + 16, NEW_VERSION_CODE)
                    elif aid == ID_VERSION_NAME:
                        struct.pack_into("<B", data, a["pos"] + 15, TYPE_STRING)
                        struct.pack_into("<I", data, a["pos"] + 8, idx_new_version_name)
                        struct.pack_into("<I", data, a["pos"] + 16, idx_new_version_name)
            elif name in LABEL_ELEMENTS:
                for a in element["attrs"]:
                    if strings[a["name"]] != "label":
                        continue
                    struct.pack_into("<B", data, a["pos"] + 15, TYPE_STRING)
                    struct.pack_into("<I", data, a["pos"] + 8, idx_new_label)
                    struct.pack_into("<I", data, a["pos"] + 16, idx_new_label)

            if name == "application":
                if app_start_pos is None:
                    app_start_pos = off
                app_depth = depth + 1
                for a in element["attrs"]:
                    if android_id(a) == ID_ALLOW_BACKUP:
                        struct.pack_into("<I", data, a["pos"] + 8, 0xFFFFFFFF)
                        struct.pack_into("<B", data, a["pos"] + 15, TYPE_INT_BOOLEAN)
                        struct.pack_into("<I", data, a["pos"] + 16, 0)
            depth += 1
        elif ctype == RES_XML_END_ELEMENT_TYPE:
            if app_depth is not None and depth == app_depth and app_end_pos is None:
                app_end_pos = off
            depth -= 1

    if app_start_pos is None or app_end_pos is None:
        raise SystemExit("could not locate <application>")

    def start_element(line, ns, name_idx, attrs):
        ext = struct.pack("<IIHHHHHH", ns, name_idx, 20, 20, len(attrs), 0, 0, 0)
        body = b"".join(attrs)
        size = 16 + len(ext) + len(body)
        return struct.pack("<HHI", RES_XML_START_ELEMENT_TYPE, 16, size) + \
            struct.pack("<II", line, 0xFFFFFFFF) + ext + body

    def attr(name_idx, value_type, value_data, raw_idx=0xFFFFFFFF):
        return struct.pack("<IIIHBBI", ns_android, name_idx, raw_idx, 8, 0, value_type, value_data)

    def activity_element(name_idx):
        element = start_element(
            0, 0xFFFFFFFF, intern("activity"),
            [attr(idx_name, TYPE_STRING, name_idx), attr(idx_exported, TYPE_INT_BOOLEAN, 0)])
        element += struct.pack("<HHI", RES_XML_END_ELEMENT_TYPE, 16, 24) + \
            struct.pack("<II", 0, 0xFFFFFFFF) + struct.pack("<II", 0xFFFFFFFF, intern("activity"))
        return element

    new_element = (activity_element(idx_activity) + activity_element(idx_idle_activity)
            + activity_element(idx_digest_activity) + activity_element(idx_digest_history_activity))

    def simple_parent_element(name_idx, attr_list):
        element = start_element(0, 0xFFFFFFFF, name_idx, attr_list)
        element += struct.pack("<HHI", RES_XML_END_ELEMENT_TYPE, 16, 24) + \
            struct.pack("<II", 0, 0xFFFFFFFF) + struct.pack("<II", 0xFFFFFFFF, name_idx)
        return element

    def permission_element():
        return simple_parent_element(idx_permission_element, [
            attr(idx_name, TYPE_STRING, idx_new_permission_name),
            attr(idx_protection_level, TYPE_INT_DEC, PROTECTION_SIGNATURE),
        ])

    manifest_children = permission_element()
    for name_idx in idx_new_uses_permissions:
        manifest_children += simple_parent_element(
            idx_uses_permission_element, [attr(idx_name, TYPE_STRING, name_idx)])

    def resource_map_chunk(ids):
        return struct.pack("<HHI", RES_XML_RESOURCE_MAP_TYPE, 8, 8 + 4 * len(ids)) + \
            struct.pack("<%dI" % len(ids), *ids)

    old_resmap_end = 8 + pool["size"] + resmap_chunk_size
    prefix = bytes(data[:8 + pool["size"]])
    before_app = bytes(data[old_resmap_end:app_start_pos])
    app_and_more = bytes(data[app_start_pos:app_end_pos])
    suffix = bytes(data[app_end_pos:])
    new_pool = build_pool(strings, style_count=pool["style_count"])
    new_resmap = resource_map_chunk(resmap)
    patched = bytearray(prefix[:8] + new_pool + new_resmap + before_app
            + manifest_children + app_and_more + new_element + suffix)
    struct.pack_into("<I", patched, 4, len(patched))

    zout = zipfile.ZipFile(dst, "w")
    for info in zin.infolist():
        blob = bytes(patched) if info.filename == "AndroidManifest.xml" else zin.read(info.filename)
        zi = zipfile.ZipInfo(info.filename, date_time=info.date_time)
        zi.compress_type = info.compress_type
        zi.external_attr = info.external_attr
        zout.writestr(zi, blob)
    zout.close()
    zin.close()
    print("patched manifest:", len(patched), "bytes ->", dst)


if __name__ == "__main__":
    main()
