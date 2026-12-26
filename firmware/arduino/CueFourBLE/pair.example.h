#pragma once
// Copy to pair.h and replace the empty string with 64 hexadecimal characters.
static constexpr char PAIR_KEY[] = "";
static_assert(sizeof(PAIR_KEY) == 65, "Configure a private 64-character pairing key");
