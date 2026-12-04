#pragma once

#include "hw_vk.h"
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

// The desktop consumes the initial HELLO before choosing a process. Keep its
// sequence, flags, identity and all HELLO fields when replaying it there.
namespace hwvk_handoff {
inline size_t padded(size_t n) { return (n + 3u) & ~size_t(3u); }

inline bool capture(const hwvk_msg& hdr, const uint8_t* data, size_t len,
                    std::string& exe, std::string& conf) {
    if (hdr.magic != HWVK_MAGIC || hdr.op != HWVK_OP_HELLO ||
        hdr.size != sizeof(hdr) + len || len < sizeof(hwvk_hello) - sizeof(hdr) || !data)
        return false;
    uint32_t fields[4];
    memcpy(fields, data, sizeof fields);
    const uint32_t path_bytes = fields[2];
    if (path_bytes > 4096 || padded(path_bytes) > len - sizeof fields) return false;
    exe.assign(reinterpret_cast<const char*>(data + sizeof fields), path_bytes);
    if (exe.find('\0') != std::string::npos) return false;
    char out[128];
    const int n = snprintf(out, sizeof out, "hwvk:%u:%u:%u:%u:%u", hdr.seq,
                           unsigned(hdr.flags), fields[0], fields[1], fields[3]);
    if (n < 0 || size_t(n) >= sizeof out) return false;
    conf.assign(out, size_t(n));
    return true;
}

inline bool rebuild(const char* exe, const char* conf, std::vector<uint8_t>& message) {
    unsigned seq = 0, flags = 0, version = 0, pid = 0, reserved = 0;
    int consumed = 0;
    if (!conf || sscanf(conf, "hwvk:%u:%u:%u:%u:%u%n", &seq, &flags, &version, &pid, &reserved, &consumed) != 5 ||
        conf[consumed] != '\0' || flags > UINT16_MAX) return false;
    const size_t path_len = exe ? strnlen(exe, 4097) : 0;
    if (path_len > 4096) return false;
    message.assign(sizeof(hwvk_hello) + padded(path_len), 0);
    hwvk_hello hello{};
    hello.hdr = {uint32_t(message.size()), HWVK_MAGIC, HWVK_OP_HELLO, uint16_t(flags), seq};
    hello.version = version;
    hello.pid = pid;
    hello.path_bytes = uint32_t(path_len);
    hello.reserved = reserved;
    memcpy(message.data(), &hello, sizeof hello);
    if (path_len) memcpy(message.data() + sizeof hello, exe, path_len);
    return true;
}
}
