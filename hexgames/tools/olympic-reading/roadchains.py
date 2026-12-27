# Copyright Ben Paul Wise. All Rights Reserved.
"""The roads that roadcheck.py checks, as (name, hexes) pairs, taken from the tracing in troads.py.

The tracing does not name its roads, so each name is the road's place in that list and its two end hexes."""
from troads import TROADS


def named(number, hexes):
    ends = hexes.split()
    return "road %d, %s to %s" % (number, ends[0], ends[-1]), hexes


ROADS = [named(number, hexes) for number, hexes in enumerate(TROADS, 1)]
