#pragma once

#include <stdint.h>
#include <stddef.h>
#include <stdio.h>

// Bit 30 identifies a surface owned by a game renderer. Bits 25-29 identify
// that renderer; the lower 25 bits are its local surface number. Renderer 0
// preserves the original game's socket and ID format.
namespace hwshare {
constexpr uint32_t games = 0x40000000u;
constexpr uint32_t renderer_shift = 25u;
constexpr uint32_t renderer_mask = 0x1fu;
constexpr uint32_t local_mask = (1u << renderer_shift) - 1u;
constexpr uint32_t make(uint32_t renderer, uint32_t local) {
    return games | ((renderer & renderer_mask) << renderer_shift) | (local & local_mask);
}
constexpr uint32_t renderer(uint32_t id) { return (id >> renderer_shift) & renderer_mask; }
inline int socket_name(char* dest, size_t capacity, uint32_t renderer_id) {
    if (!dest || !capacity || renderer_id > renderer_mask) return -1;
    constexpr const char* base = "hyperwin-gpu-shares";
    const int n = renderer_id == 0 ? snprintf(dest, capacity, "%s", base)
                                   : snprintf(dest, capacity, "%s-%u", base, renderer_id);
    return n < 0 || size_t(n) >= capacity ? -1 : n;
}
}
