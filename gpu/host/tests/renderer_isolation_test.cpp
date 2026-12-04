#include "../renderer_heap.h"
#include "../hwd3d/share_namespace.h"
#include <cassert>
#include <cstdint>
#include <set>
#include <string>

int main() {
    constexpr uint64_t page = 4096;
    constexpr uint64_t size = 512ull * 1024 * 1024;
    // Exercise every supported partition count, including counts that do not
    // divide the game half evenly. Every page must belong to exactly one slot.
    for (uint32_t count = 1; count <= 21; ++count) {
        uint64_t end = size / 2;
        for (uint32_t index = 0; index < count; ++index) {
            auto range = renderer_heap::game_range(size, page, index, count);
            assert(range.size && range.offset == end);
            assert(range.offset % page == 0 && range.size % page == 0);
            end = range.offset + range.size;
        }
        assert(end == size);
    }
    assert(renderer_heap::game_range(size, page, 1, 1).size == 0);
    assert(renderer_heap::game_range(size, page, 0, 0).size == 0);
    assert(renderer_heap::game_range(size, 3, 0, 1).size == 0);
    std::set<uint32_t> ids;
    std::set<std::string> sockets;
    for (uint32_t renderer = 0; renderer <= hwshare::renderer_mask; ++renderer) {
        char socket[108]{};
        assert(hwshare::socket_name(socket, sizeof socket, renderer) > 0);
        assert(sockets.insert(socket).second);
        if (!renderer) assert(std::string(socket) == "hyperwin-gpu-shares");
        for (uint32_t local = 1; local <= 100; ++local) {
            const uint32_t id = hwshare::make(renderer, local);
            assert((id & hwshare::games) != 0);
            assert(hwshare::renderer(id) == renderer);
            assert(ids.insert(id).second);
        }
    }
    assert(hwshare::make(0, 1) == 0x40000001u);
    char tiny[4]{};
    assert(hwshare::socket_name(tiny, sizeof tiny, 1) < 0);
    assert(hwshare::socket_name(tiny, sizeof tiny, hwshare::renderer_mask + 1) < 0);
}
