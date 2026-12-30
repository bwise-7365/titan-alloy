// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include "TransferJob.hpp"

namespace qdc::local::transfer {
// Packs the selected items. Unlike a copy, an archive is all or nothing, so one
// bad item stops the job.
void createArchive(TransferJob&, const Path& name);
} // namespace qdc::local::transfer

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
