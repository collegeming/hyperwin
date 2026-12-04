#include "../hwvk/handoff.h"
#include <cassert>
#include <cstring>
#include <string>
#include <vector>

int main() {
    const std::string path = "C:\\Games\\Test Ω😀\\render.exe";
    const std::string conf = "hwvk:2048:1:7:4294967295:42";
    std::vector<uint8_t> first, second;
    assert(hwvk_handoff::rebuild(path.c_str(), conf.c_str(), first));
    hwvk_msg hdr{};
    memcpy(&hdr, first.data(), sizeof hdr);
    std::string decodedPath, decodedConf;
    assert(hwvk_handoff::capture(hdr, first.data() + sizeof hdr, first.size() - sizeof hdr, decodedPath, decodedConf));
    assert(decodedPath == path && decodedConf == conf);
    assert(hwvk_handoff::rebuild(decodedPath.c_str(), decodedConf.c_str(), second));
    assert(first == second);
    assert(!hwvk_handoff::rebuild(path.c_str(), "hwvk:1:65536:1:2:3", second));
    assert(!hwvk_handoff::rebuild(path.c_str(), "hwvk:1:0:1:2:3junk", second));
    assert(!hwvk_handoff::rebuild(std::string(4097, 'x').c_str(), conf.c_str(), second));
    assert(!hwvk_handoff::capture(hdr, first.data() + sizeof hdr, first.size() - sizeof hdr - 1, decodedPath, decodedConf));
    first[sizeof(hwvk_hello)] = 0;
    assert(!hwvk_handoff::capture(hdr, first.data() + sizeof hdr, first.size() - sizeof hdr, decodedPath, decodedConf));
}
