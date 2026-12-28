// Compatibility shim for librime 1.19.0 debug builds.
// Upstream fixed this in b15f0138 by making the constant constexpr; remove this
// file when RimeFlow moves to a librime release containing that fix.

#include <rime/dict/vocabulary.h>

namespace rime {

const size_t Code::kIndexCodeMaxLength;

}  // namespace rime
