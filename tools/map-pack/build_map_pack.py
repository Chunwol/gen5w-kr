"""Offline road-graph compiler producing G5M1 v1 binary packs for CompactMapPackReader."""
from __future__ import annotations

import argparse
import json
import math
from pathlib import Path
import struct
import tempfile

MAGIC = b'G5M1'
VERSION = 1
DEFAULT_CELL_SIZE_E5 = 5000  # 0.05 deg (~5.5 km)

DIR_TOKEN_TO_BIT = {
    'none': 1,
    'through': 1,
    'straight': 1,
    'slight_right': 2,
    'right': 3,
    'sharp_right': 4,
    'reverse': 5,
    'u_turn': 5,
    'sharp_left': 6,
    'left': 7,
    'slight_left': 8,
    'merge_to_right': 2,
    'merge_to_left': 8,
}

HWY_CLASS = {
    'motorway': 2,
    'motorway_link': 2,
    'trunk': 2,
    'trunk_link': 2,
    'primary': 1,
    'primary_link': 1,
    'secondary': 1,
    'tertiary': 1,
}


def haversine_m(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    r = 6371000.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp = math.radians(lat2 - lat1)
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp / 2.0) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2.0) ** 2
    return 2.0 * r * math.asin(min(1.0, math.sqrt(a)))


def bearing_deg(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dl = math.radians(lon2 - lon1)
    y = math.sin(dl) * math.cos(p2)
    x = math.cos(p1) * math.sin(p2) - math.sin(p1) * math.cos(p2) * math.cos(dl)
    return (math.degrees(math.atan2(y, x)) + 360.0) % 360.0


def parse_turn_lanes(expr: str | None) -> list[int]:
    if not expr:
        return []
    masks: list[int] = []
    for lane_tok in expr.split('|')[:8]:
        mask = 0
        for part in lane_tok.split(';'):
            d = DIR_TOKEN_TO_BIT.get(part.strip().lower(), 0)
            if d > 0:
                mask |= 1 << (d - 1)
        if mask == 0:
            mask = 1  # straight fallback for unspecified lane
        masks.append(mask)
    return masks


def coord_cell(deg: float, cell_size_e5: int) -> int:
    return math.floor(round(deg * 100000.0) / cell_size_e5)


def compile_graph(graph: dict, cell_size_e5: int = DEFAULT_CELL_SIZE_E5) -> bytes:
    nodes_in = graph.get('nodes', [])
    edges_in = graph.get('edges', [])

    node_id_map: dict[object, int] = {}
    node_records: list[tuple[int, int, int]] = []
    for idx, node in enumerate(nodes_in):
        nid = node.get('id', idx)
        node_id_map[nid] = idx
        lat_e6 = int(round(float(node['lat']) * 1_000_000.0))
        lon_e6 = int(round(float(node['lon']) * 1_000_000.0))
        flags = 1 if node.get('roundabout') else 0
        node_records.append((lat_e6, lon_e6, flags))

    str_buf = bytearray()
    str_cache: dict[str, tuple[int, int]] = {}

    def intern_str(text: str) -> tuple[int, int]:
        if not text:
            return (-1, 0)
        cached = str_cache.get(text)
        if cached is not None:
            return cached
        raw = text.encode('utf-8')
        off = len(str_buf)
        str_buf.extend(raw)
        pair = (off, len(raw))
        str_cache[text] = pair
        return pair

    expanded_edges: list[tuple[int, int, float, float, int, int, int, int, bytes]] = []
    for edge in edges_in:
        u = node_id_map[edge['from']]
        v = node_id_map[edge['to']]
        oneway = bool(edge.get('oneway', True))
        name = str(edge.get('name') or '')
        name_off, name_len = intern_str(name)
        hwy = HWY_CLASS.get(str(edge.get('highway', 'local')).lower(), int(edge.get('highway_class', 0)))
        ramp = 1 if edge.get('ramp') or str(edge.get('highway', '')).endswith('_link') else 0
        lane_masks = parse_turn_lanes(edge.get('turn_lanes'))

        def add_dir(a: int, b: int, masks: list[int]) -> None:
            lat1, lon1 = node_records[a][0] / 1e6, node_records[a][1] / 1e6
            lat2, lon2 = node_records[b][0] / 1e6, node_records[b][1] / 1e6
            dist_dm = min(65535, max(1, int(round(haversine_m(lat1, lon1, lat2, lon2) * 10.0))))
            hdg2 = int(round(bearing_deg(lat1, lon1, lat2, lon2) / 2.0)) % 180
            eflags = (hwy & 0x03) | ((1 if oneway else 0) << 2) | (ramp << 3)
            padded = bytes(masks[:8]) + b'\x00' * max(0, 8 - len(masks[:8]))
            expanded_edges.append((a, b, dist_dm, hdg2, eflags, name_off, name_len, len(masks[:8]), padded))

        add_dir(u, v, lane_masks)
        if not oneway:
            add_dir(v, u, parse_turn_lanes(edge.get('turn_lanes_backward')))

    cells: dict[tuple[int, int], set[int]] = {}
    for eid, (a, b, *_rest) in enumerate(expanded_edges):
        for nid in (a, b):
            lat = node_records[nid][0] / 1e6
            lon = node_records[nid][1] / 1e6
            key = (coord_cell(lat, cell_size_e5), coord_cell(lon, cell_size_e5))
            cells.setdefault(key, set()).add(eid)
        mid_lat = (node_records[a][0] + node_records[b][0]) / 2e6
        mid_lon = (node_records[a][1] + node_records[b][1]) / 2e6
        mkey = (coord_cell(mid_lat, cell_size_e5), coord_cell(mid_lon, cell_size_e5))
        cells.setdefault(mkey, set()).add(eid)

    sorted_cells = sorted(cells.items(), key=lambda kv: kv[0])
    cell_records: list[tuple[int, int, int, int]] = []
    edge_pool: list[int] = []
    for (clat, clon), eids in sorted_cells:
        off = len(edge_pool)
        elist = sorted(eids)
        edge_pool.extend(elist)
        cell_records.append((clat, clon, off, len(elist)))

    out = bytearray()
    out.extend(struct.pack(
        '>4sHHIIIIII',
        MAGIC,
        VERSION,
        0,
        cell_size_e5,
        len(node_records),
        len(expanded_edges),
        len(cell_records),
        len(edge_pool),
        len(str_buf),
    ))
    for lat_e6, lon_e6, nflags in node_records:
        out.extend(struct.pack('>iiB', lat_e6, lon_e6, nflags))
    for a, b, dist_dm, hdg2, eflags, name_off, name_len, lcnt, lbytes in expanded_edges:
        out.extend(struct.pack('>iiHBBiHBB8s', a, b, dist_dm, hdg2, eflags, name_off, name_len, lcnt, 0, lbytes))
    for clat, clon, pool_off, pool_len in cell_records:
        out.extend(struct.pack('>iiii', clat, clon, pool_off, pool_len))
    for eid in edge_pool:
        out.extend(struct.pack('>i', eid))
    out.extend(str_buf)
    return bytes(out)


def self_test() -> None:
    fixture = {
        'nodes': [
            {'id': 'start', 'lat': 37.50000, 'lon': 127.00000},
            {'id': 'junc', 'lat': 37.50150, 'lon': 127.00000},
            {'id': 'north', 'lat': 37.50250, 'lon': 127.00000},
            {'id': 'east', 'lat': 37.50150, 'lon': 127.00120},
            {'id': 'diag', 'lat': 37.50240, 'lon': 127.00100},
        ],
        'edges': [
            {
                'from': 'start',
                'to': 'junc',
                'name': 'Gyeongbu Expwy',
                'highway': 'motorway',
                'oneway': True,
                'turn_lanes': 'through|through|slight_right;right|right',
            },
            {'from': 'junc', 'to': 'north', 'name': 'Gyeongbu Expwy', 'highway': 'motorway', 'oneway': True},
            {'from': 'junc', 'to': 'east', 'name': 'Pangyo IC', 'highway': 'motorway_link', 'oneway': True},
            {'from': 'junc', 'to': 'diag', 'name': 'Bundang-ro', 'highway': 'primary', 'oneway': True},
        ],
    }
    blob = compile_graph(fixture)
    magic, ver, _res, csize, ncnt, ecnt, ccnt, pcnt, slen = struct.unpack('>4sHHIIIIII', blob[:32])
    expected_len = 32 + ncnt * 9 + ecnt * 28 + ccnt * 16 + pcnt * 4 + slen
    assert magic == MAGIC and ver == 1 and csize == DEFAULT_CELL_SIZE_E5
    assert ncnt == 5 and ecnt == 4 and len(blob) == expected_len
    with tempfile.NamedTemporaryFile(suffix='.g5m', delete=True) as tf:
        tf.write(blob)
        tf.flush()
        assert Path(tf.name).stat().st_size == expected_len
    print(f'PASS map-pack compiler self-test ({len(blob)} bytes, nodes={ncnt}, edges={ecnt})')


def main() -> None:
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument('--input', type=Path, help='JSON road graph input')
    p.add_argument('--output', type=Path, help='Binary .g5m output path')
    p.add_argument('--cell-size-e5', type=int, default=DEFAULT_CELL_SIZE_E5)
    p.add_argument('--self-test', action='store_true')
    args = p.parse_args()
    if args.self_test:
        self_test()
        return
    if not args.input or not args.output:
        p.error('--input and --output are required unless --self-test is set')
    graph = json.loads(args.input.read_text(encoding='utf-8'))
    blob = compile_graph(graph, cell_size_e5=args.cell_size_e5)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_bytes(blob)
    print(f'Compiled {args.output} ({len(blob)} bytes)')


if __name__ == '__main__':
    main()
