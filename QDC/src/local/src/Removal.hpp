// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------

#pragma once

#include "SourceTree.hpp"
#include <map>

namespace qdc::local::transfer {
// The verified copy of a tree that is being moved to another volume.
struct VerifiedCopy {
    Path target;
    const std::map<Path, FileStamp>& outputs;
};

// Deletes the tree. For a move, nothing is deleted unless its copy is still
// there and intact.
void removeTree(TransferJob&, const SourceTree&, const Node&, const VerifiedCopy* = nullptr);

void deleteItems(TransferJob&);
void recycleItems(TransferJob&, const app::ITrash*);
} // namespace qdc::local::transfer

// ----------------------------------------------
// Copyright Ben Paul Wise. All Rights Reserved.
// ----------------------------------------------
