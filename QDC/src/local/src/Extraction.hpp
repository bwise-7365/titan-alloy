// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include "TransferJob.hpp"

namespace qdc::local {
class LocalDirectoryReader;
}

namespace qdc::local::transfer {
// Copies selected members out of an archive. The reader, if there is one,
// supplies its cached index.
void extractItems(TransferJob&, const LocalDirectoryReader*);
} // namespace qdc::local::transfer

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
