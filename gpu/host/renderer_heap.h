#pragma once
#include <stdint.h>

// The first half belongs to the desktop. The rest is divided into page-aligned,
// disjoint slices for game renderers. The renderer count must remain fixed for
// a VM lifetime so a live guest grant cannot move into another renderer's slice.
namespace renderer_heap {
struct Range { uint64_t offset; uint64_t size; };
constexpr Range game_range(uint64_t heap_size, uint64_t page, uint32_t index, uint32_t count) {
    if (!page || !count || index >= count || (page & (page - 1))) return {0, 0};
    const uint64_t size = heap_size & ~(page - 1);
    const uint64_t first = (size / 2) & ~(page - 1);
    const uint64_t pages = (size - first) / page;
    if (pages < count) return {0, 0};
    const uint64_t begin = pages * index / count;
    const uint64_t end = pages * (uint64_t(index) + 1) / count;
    return {first + begin * page, (end - begin) * page};
}
}
