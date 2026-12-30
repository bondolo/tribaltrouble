#!/usr/bin/env python3
"""Deterministically composites matching high-res foliage islands from TGA originals
onto the 2005 UV layouts for trees.png, viking_trees.png, and viking_plants.png.

Run with:
  /Applications/Blender.app/Contents/MacOS/Blender \
    --background --python-exit-code 1 --python tools/scripts/composite_foliage_originals.py -- \
    --tga-dir /Users/mike/Downloads/TGAs \
    --out-dir /path/to/out \
    --sheet-dir /path/to/sheets
"""

from __future__ import annotations

import argparse
import math
import struct
import subprocess
import sys
import tempfile
import zlib
from collections import deque
from pathlib import Path

import bpy
import numpy as np


def parse_args() -> argparse.Namespace:
    argv = sys.argv
    script_args = argv[argv.index("--") + 1 :] if "--" in argv else []
    parser = argparse.ArgumentParser(description="Composite TGA foliage islands onto 2005 UV layouts.")
    parser.add_argument("--tga-dir", required=True, help="Directory containing trees.tga, viking_trees.tga, viking_plants.tga")
    parser.add_argument("--out-dir", required=True, help="Output directory for composited 1024x1024 RGBA PNGs")
    parser.add_argument("--sheet-dir", required=False, help="Optional directory for 3-column verification sheets")
    parser.add_argument("--legacy-ref", default="assets-legacy-2005", help="Git ref for 2005 baseline PNGs")
    return parser.parse_args(script_args)


def load_rgba_topdown(path: Path) -> np.ndarray:
    img = bpy.data.images.load(str(path), check_existing=False)
    img.colorspace_settings.name = "Non-Color"
    w, h = img.size[0], img.size[1]
    px = np.empty(w * h * 4, dtype=np.float32)
    img.pixels.foreach_get(px)
    bpy.data.images.remove(img)
    return px.reshape(h, w, 4)[::-1, :, :].copy()


def load_git_rgba(repo_root: Path, git_ref: str, rel_path: str, tmp_dir: Path) -> np.ndarray:
    raw = subprocess.check_output(["git", "-C", str(repo_root), "show", f"{git_ref}:{rel_path}"])
    out_path = tmp_dir / f"leg_{Path(rel_path).name}"
    out_path.write_bytes(raw)
    return load_rgba_topdown(out_path)


def write_rgba_png(path: Path, rgba_f: np.ndarray) -> None:
    arr = np.clip(np.rint(rgba_f * 255.0), 0, 255).astype(np.uint8)
    h, w, _ = arr.shape
    raw_rows = np.concatenate([np.zeros((h, 1), dtype=np.uint8), arr.reshape(h, w * 4)], axis=1).tobytes()
    compressed = zlib.compress(raw_rows, level=6)

    def chunk(ctype: bytes, payload: bytes) -> bytes:
        crc = zlib.crc32(ctype + payload) & 0xFFFFFFFF
        return struct.pack(">I", len(payload)) + ctype + payload + struct.pack(">I", crc)

    ihdr = struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("wb") as f:
        f.write(b"\x89PNG\r\n\x1a\n")
        f.write(chunk(b"IHDR", ihdr))
        f.write(chunk(b"IDAT", compressed))
        f.write(chunk(b"IEND", b""))


def write_rgb_png(path: Path, rgb_u8: np.ndarray) -> None:
    h, w, _ = rgb_u8.shape
    raw_rows = np.concatenate([np.zeros((h, 1), dtype=np.uint8), rgb_u8.reshape(h, w * 3)], axis=1).tobytes()
    compressed = zlib.compress(raw_rows, level=6)

    def chunk(ctype: bytes, payload: bytes) -> bytes:
        crc = zlib.crc32(ctype + payload) & 0xFFFFFFFF
        return struct.pack(">I", len(payload)) + ctype + payload + struct.pack(">I", crc)

    ihdr = struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("wb") as f:
        f.write(b"\x89PNG\r\n\x1a\n")
        f.write(chunk(b"IHDR", ihdr))
        f.write(chunk(b"IDAT", compressed))
        f.write(chunk(b"IEND", b""))


def srgb_to_linear(arr: np.ndarray) -> np.ndarray:
    return np.where(arr <= 0.04045, arr / 12.92, np.power((np.maximum(arr, 0.0) + 0.055) / 1.055, 2.4))


def linear_to_srgb(arr: np.ndarray) -> np.ndarray:
    c = np.clip(arr, 0.0, 1.0)
    return np.where(c <= 0.0031308, c * 12.92, 1.055 * np.power(np.maximum(c, 0.0), 1.0 / 2.4) - 0.055)


def linear_to_oklab(rgb: np.ndarray) -> np.ndarray:
    r, g, b = rgb[..., 0], rgb[..., 1], rgb[..., 2]
    l = 0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b
    m = 0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b
    s = 0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b
    l_, m_, s_ = np.cbrt(l), np.cbrt(m), np.cbrt(s)
    L = 0.2104542553 * l_ + 0.7936177850 * m_ - 0.0040720468 * s_
    a = 1.9779984951 * l_ - 2.4285922050 * m_ + 0.4505937099 * s_
    bv = 0.0259040371 * l_ + 0.7827717662 * m_ - 0.8086757660 * s_
    return np.stack([L, a, bv], axis=-1)


def oklab_to_linear(lab: np.ndarray) -> np.ndarray:
    L, a, b = lab[..., 0], lab[..., 1], lab[..., 2]
    l_ = L + 0.3963377774 * a + 0.2158037573 * b
    m_ = L - 0.1055613458 * a - 0.0638541728 * b
    s_ = L - 0.0894841775 * a - 1.2914855480 * b
    l, m, s = l_ * l_ * l_, m_ * m_ * m_, s_ * s_ * s_
    r = 4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s
    g = -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s
    bv = -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s
    return np.stack([r, g, bv], axis=-1)


def resize_bilinear(src: np.ndarray, dst_h: int, dst_w: int) -> np.ndarray:
    sh, sw, c = src.shape
    if sh == dst_h and sw == dst_w:
        return src.copy()
    yy = (np.arange(dst_h, dtype=np.float32) + 0.5) * (sh / dst_h) - 0.5
    xx = (np.arange(dst_w, dtype=np.float32) + 0.5) * (sw / dst_w) - 0.5
    yy = np.clip(yy, 0.0, sh - 1.0)
    xx = np.clip(xx, 0.0, sw - 1.0)
    y0 = np.floor(yy).astype(np.int32)
    x0 = np.floor(xx).astype(np.int32)
    y1 = np.minimum(y0 + 1, sh - 1)
    x1 = np.minimum(x0 + 1, sw - 1)
    wy = (yy - y0)[:, None, None]
    wx = (xx - x0)[None, :, None]
    top = src[y0][:, x0] * (1.0 - wx) + src[y0][:, x1] * wx
    bot = src[y1][:, x0] * (1.0 - wx) + src[y1][:, x1] * wx
    return top * (1.0 - wy) + bot * wy


def dilate_mask_bfs(mask: np.ndarray, radius: int) -> np.ndarray:
    h, w = mask.shape
    dist = np.full((h, w), -1, dtype=np.int32)
    q: deque[tuple[int, int]] = deque()
    ys, xs = np.nonzero(mask)
    for y, x in zip(ys.tolist(), xs.tolist()):
        dist[y, x] = 0
        q.append((y, x))
    while q:
        cy, cx = q.popleft()
        nd = dist[cy, cx] + 1
        if nd > radius:
            continue
        for dy, dx in ((-1, 0), (1, 0), (0, -1), (0, 1)):
            ny, nx = cy + dy, cx + dx
            if 0 <= ny < h and 0 <= nx < w and dist[ny, nx] == -1:
                dist[ny, nx] = nd
                q.append((ny, nx))
    return dist >= 0


def bfs_dilate_rgb(rgba: np.ndarray, alpha_thresh: float = 0.78, max_dist: int = 16) -> np.ndarray:
    out = rgba.copy()
    h, w, _ = out.shape
    dist = np.full((h, w), -1, dtype=np.int32)
    q: deque[tuple[int, int]] = deque()
    ys, xs = np.nonzero(out[..., 3] >= alpha_thresh)
    for y, x in zip(ys.tolist(), xs.tolist()):
        dist[y, x] = 0
        q.append((y, x))
    while q:
        cy, cx = q.popleft()
        nd = dist[cy, cx] + 1
        if nd > max_dist:
            continue
        rgb = out[cy, cx, :3]
        for dy, dx in ((-1, 0), (1, 0), (0, -1), (0, 1)):
            ny, nx = cy + dy, cx + dx
            if 0 <= ny < h and 0 <= nx < w and dist[ny, nx] == -1:
                dist[ny, nx] = nd
                out[ny, nx, :3] = rgb
                q.append((ny, nx))
    return out


def tone_match_oklab(src_rgba: np.ndarray, leg_rgba: np.ndarray, mask: np.ndarray | None = None) -> np.ndarray:
    """Matches src_rgba's Oklab (L, a, b) median/spread to leg_rgba on opaque overlapping pixels."""
    out = src_rgba.copy()
    h, w, _ = out.shape
    leg = resize_bilinear(leg_rgba, h, w)
    valid = (out[..., 3] >= 0.7) & (leg[..., 3] >= 0.7)
    if mask is not None:
        valid &= mask
    if valid.sum() < 64:
        return out
    src_lab = linear_to_oklab(srgb_to_linear(out[..., :3]))
    leg_lab = linear_to_oklab(srgb_to_linear(leg[..., :3]))
    for ch, max_shift in ((0, 0.14), (1, 0.045), (2, 0.055)):
        s_vals = src_lab[..., ch][valid]
        l_vals = leg_lab[..., ch][valid]
        delta = float(np.median(l_vals) - np.median(s_vals))
        delta = max(-max_shift, min(max_shift, delta))
        if ch == 0:
            # Gentle scale + median shift for foliage lightness.
            s_std = max(0.02, float(np.std(s_vals)))
            l_std = max(0.02, float(np.std(l_vals)))
            gain = max(0.75, min(1.25, l_std / s_std))
            s_med = float(np.median(s_vals))
            l_med = float(np.median(l_vals))
            transformed = (src_lab[..., ch] - s_med) * (0.5 + 0.5 * gain) + l_med
            src_lab[..., ch] = np.clip(transformed, 0.0, 1.0)
        else:
            src_lab[..., ch] = np.clip(src_lab[..., ch] + delta * 0.85, -0.4, 0.4)
    rgb = linear_to_srgb(oklab_to_linear(src_lab))
    apply_mask = (out[..., 3] > 0.01) if mask is None else ((out[..., 3] > 0.01) & mask)
    out[..., :3] = np.where(apply_mask[..., None], rgb, out[..., :3])
    return out


def warp_affine_rgba(src: np.ndarray, out_h: int, out_w: int, src_cx: float, src_cy: float, dst_cx: float, dst_cy: float, angle_deg: float, sx: float = 1.0, sy: float = 1.0) -> np.ndarray:
    """Inverse-maps dst (x,y) -> src (x,y) with bilinear interpolation."""
    yy, xx = np.mgrid[0:out_h, 0:out_w].astype(np.float32)
    dx = xx - dst_cx
    dy = yy - dst_cy
    rad = math.radians(-angle_deg)
    ca = math.cos(rad)
    sa = math.sin(rad)
    rx = (ca * dx - sa * dy) / sx + src_cx
    ry = (sa * dx + ca * dy) / sy + src_cy
    inside = (rx >= 0.0) & (rx < src.shape[1] - 1.0) & (ry >= 0.0) & (ry < src.shape[0] - 1.0)
    rx_c = np.clip(rx, 0.0, src.shape[1] - 1.001)
    ry_c = np.clip(ry, 0.0, src.shape[0] - 1.001)
    x0 = np.floor(rx_c).astype(np.int32)
    y0 = np.floor(ry_c).astype(np.int32)
    tx = (rx_c - x0)[..., None]
    ty = (ry_c - y0)[..., None]
    c00 = src[y0, x0]
    c10 = src[y0, x0 + 1]
    c01 = src[y0 + 1, x0]
    c11 = src[y0 + 1, x0 + 1]
    val = (c00 * (1.0 - tx) + c10 * tx) * (1.0 - ty) + (c01 * (1.0 - tx) + c11 * tx) * ty
    out = np.zeros((out_h, out_w, 4), dtype=np.float32)
    out[inside] = val[inside]
    return out


def composite_over(dst: np.ndarray, src: np.ndarray, mask: np.ndarray | None = None) -> np.ndarray:
    out = dst.copy()
    if mask is not None:
        out[mask] = src[mask]
    else:
        sa = src[..., 3:4]
        out[..., :3] = src[..., :3] * sa + out[..., :3] * (1.0 - sa)
        out[..., 3] = np.maximum(out[..., 3], src[..., 3])
    return out


def bbox_of_mask(mask: np.ndarray) -> tuple[int, int, int, int]:
    ys, xs = np.nonzero(mask)
    if len(xs) == 0:
        return 0, 0, 0, 0
    return int(xs.min()), int(ys.min()), int(xs.max()) + 1, int(ys.max()) + 1


def composite_viking_plants(tga: np.ndarray, cur: np.ndarray, leg: np.ndarray) -> np.ndarray:
    """Copies 1:1 green islands from viking_plants.tga and keeps current remastered red berry branches."""
    h, w, _ = tga.shape
    out = tone_match_oklab(tga, leg)
    yy, xx = np.mgrid[0:h, 0:w]
    # Top-left red berry branch zone (above green fronds, left of x=780).
    berry_zone = (yy < 305) & (xx < 785)
    out[berry_zone] = cur[berry_zone]
    return bfs_dilate_rgb(out, alpha_thresh=0.75, max_dist=16)


def composite_trees(tga: np.ndarray, cur: np.ndarray, leg: np.ndarray) -> np.ndarray:
    """Composites trees.tga onto the 2005 UV layout: rotates dead palm frond and widens hardwood trunk."""
    h, w, _ = tga.shape
    leg_up = resize_bilinear(leg, h, w)
    yy, xx = np.mgrid[0:h, 0:w]

    # Start from clean canvas so warped islands never collide with source locations.
    out = np.zeros_like(tga)

    # 1. Exact 1:1 islands from trees.tga (palm trunk, green frond, fern cluster, vines, bare branch).
    palm_trunk_zone = (yy < 245) & (xx < 720) & (leg_up[..., 3] > 0.05)
    green_frond_zone = (yy < 515) & (xx >= 705)
    fern_zone = (yy >= 680) & (xx < 405) & (leg_up[..., 3] > 0.05)
    vine_zone = (yy >= 490) & (xx >= 305) & (xx < 630)
    bare_branch_zone = (yy >= 505) & (xx >= 610)

    # Only copy pixels where TGA has valid alpha inside a dilated 2005 safety envelope.
    vine_safe = dilate_mask_bfs(leg_up[..., 3] > 0.05, 8)
    for zone in (palm_trunk_zone, green_frond_zone, fern_zone, bare_branch_zone):
        out[zone] = tga[zone]
    out[vine_zone & vine_safe] = tga[vine_zone & vine_safe]

    # Preserve exact fern cluster silhouette from 2005/current where trees.tga trunk tip overlaps.
    fern_copy = fern_zone & (tga[..., 3] > 0.05)
    out[fern_copy] = tga[fern_copy]
    out = tone_match_oklab(out, leg_up, mask=(palm_trunk_zone | green_frond_zone | fern_zone | vine_zone | bare_branch_zone))

    # 2. Keep current remastered hardwood trunk bark (seamless full-height silhouette matching 2005 UV)
    # BEFORE compositing the dead palm frond so the trunk never clips the frond.
    leg_hw_mask = (yy >= 215) & (yy < 925) & (xx < 425) & (leg_up[..., 3] > 0.5) & (~((yy >= 680) & (xx >= 90)))
    out[leg_hw_mask] = cur[leg_hw_mask]

    # 3. Rotate horizontal tan dead palm frond (y=222..478, x=0..480) to match 2005 diagonal frond.
    tga_dead_mask = (yy >= 222) & (yy < 478) & (xx < 480) & (~((xx < 65) & (yy < 245))) & (tga[..., 3] > 0.15)
    # Exclude the hardwood trunk's right edge so IoU tracks the diagonal frond itself.
    leg_dead_mask = (yy >= 175) & (yy < 515) & (xx >= 380) & (xx < 690) & (leg_up[..., 3] > 0.25) & (~leg_hw_mask)
    sx0, sy0, sx1, sy1 = bbox_of_mask(tga_dead_mask)
    dx0, dy0, dx1, dy1 = bbox_of_mask(leg_dead_mask)
    scx, scy = (sx0 + sx1) * 0.5, (sy0 + sy1) * 0.5
    dcx, dcy = (dx0 + dx1) * 0.5, (dy0 + dy1) * 0.5

    dead_only = np.zeros_like(tga)
    dead_only[tga_dead_mask] = tga[tga_dead_mask]
    best_score = -1.0
    best_angle = 44.0
    best_warped = dead_only
    for angle in range(34, 62, 2):
        warped = warp_affine_rgba(dead_only, h, w, scx, scy, dcx, dcy, float(angle), sx=1.0, sy=1.0)
        wa = warped[..., 3] > 0.25
        inter = float(np.logical_and(wa, leg_dead_mask).sum())
        union = float(np.logical_or(wa, leg_dead_mask).sum())
        iou = inter / max(1.0, union)
        if iou > best_score:
            best_score = iou
            best_angle = float(angle)
            best_warped = warped
    for step in (-1.5, -1.0, -0.5, 0.5, 1.0, 1.5):
        angle = best_angle + step
        warped = warp_affine_rgba(dead_only, h, w, scx, scy, dcx, dcy, angle, sx=1.0, sy=1.0)
        wa = warped[..., 3] > 0.25
        iou = float(np.logical_and(wa, leg_dead_mask).sum()) / max(1.0, float(np.logical_or(wa, leg_dead_mask).sum()))
        if iou > best_score:
            best_score = iou
            best_angle = angle
            best_warped = warped
    print(f"[composite_foliage] trees dead frond aligned angle={best_angle:.1f} deg, alpha IoU={best_score:.3f}")
    best_warped = tone_match_oklab(best_warped, leg_up, mask=(yy >= 175) & (yy < 525) & (xx >= 360) & (xx < 700))
    dead_paste_zone = (yy >= 170) & (yy < 530) & (xx >= 340) & (xx < 705) & (best_warped[..., 3] > 0.05) & (~leg_hw_mask)
    out[dead_paste_zone] = best_warped[dead_paste_zone]

    # Re-apply current/TGA fern cluster on top so lower-left fern leaves stay crisp and untouched.
    fern_keep = (yy >= 680) & (xx >= 45) & (xx < 405) & (cur[..., 3] > 0.05)
    out[fern_keep] = cur[fern_keep]

    return bfs_dilate_rgb(out, alpha_thresh=0.75, max_dist=16)


def composite_viking_trees(tga: np.ndarray, cur: np.ndarray, leg: np.ndarray) -> np.ndarray:
    """Transplants pine bough and trunk bark from viking_trees.tga; keeps current remaster for bare branch & oak canopy."""
    h, w, _ = tga.shape
    leg_up = resize_bilinear(leg, h, w)
    out = cur.copy()
    yy, xx = np.mgrid[0:h, 0:w]

    tga_matched = tone_match_oklab(tga, leg_up)

    # Identify flat dark olive-green gutter pixels in legacy/current (never overwrite those with bark).
    cur_r, cur_g, cur_b = cur[..., 0], cur[..., 1], cur[..., 2]
    cur_lum = 0.2126 * cur_r + 0.7152 * cur_g + 0.0722 * cur_b
    is_gutter = (cur_g > cur_r * 1.02) & (cur_lum < 0.14) & (cur[..., 3] > 0.5)
    tga_r, tga_g, tga_b = tga[..., 0], tga[..., 1], tga[..., 2]
    tga_lum = 0.2126 * tga_r + 0.7152 * tga_g + 0.0722 * tga_b
    tga_is_bark = (tga[..., 3] > 0.5) & (~((tga_g > tga_r * 1.02) & (tga_lum < 0.14))) & (tga_lum > 0.06)

    # 1. Top-right pine bough (clean 1:1 transplant from TGA).
    pine_card = (yy < 455) & (xx >= 505) & (cur[..., 3] < 0.99)
    out[pine_card] = 0.0
    pine_copy = (yy < 455) & (xx >= 505) & (dilate_mask_bfs(leg_up[..., 3] < 0.5, 4)) & (tga_matched[..., 3] > 0.05)
    out[pine_copy] = tga_matched[pine_copy]

    # 2. Left/top/bottom-right trunk bark regions (only over actual non-gutter bark pixels in both cur and tga,
    # keeping clear of the diagonal oak-canopy cutout edge so no dark sliver bleeds into the triangle seam).
    near_cutout = dilate_mask_bfs(leg_up[..., 3] < 0.5, 6)
    left_bark_zone = (
        (xx < 430) & (yy < 450) & (~is_gutter) & (~near_cutout) & (cur[..., 3] > 0.5) & (leg_up[..., 3] > 0.5) & tga_is_bark
    )
    left_lower_bark = (
        (xx < 155)
        & (yy >= 450)
        & (yy < 710)
        & (~is_gutter)
        & (~near_cutout)
        & (cur[..., 3] > 0.5)
        & (leg_up[..., 3] > 0.5)
        & tga_is_bark
    )
    top_bark_zone = (
        (xx >= 420)
        & (xx < 650)
        & (yy < 165)
        & (~is_gutter)
        & (~near_cutout)
        & (cur[..., 3] > 0.5)
        & (leg_up[..., 3] > 0.5)
        & tga_is_bark
    )
    br_bark = (
        (xx >= 805)
        & (yy >= 530)
        & (~is_gutter)
        & (~near_cutout)
        & (cur[..., 3] > 0.5)
        & (leg_up[..., 3] > 0.5)
        & tga_is_bark
        & (cur_lum > 0.07)
    )
    bark_mask = left_bark_zone | left_lower_bark | top_bark_zone | br_bark
    out[bark_mask] = tga_matched[bark_mask]

    # 3. Fill missing mid-right oak bark knot/cap using bark texture sampled from viking_trees.tga,
    # strictly masked to the existing non-gutter bark pixels in `cur`!
    cap_mask = (xx >= 800) & (xx < 975) & (yy >= 400) & (yy < 540) & (cur[..., 3] > 0.5) & (~is_gutter)
    # Exclude pure bare-branch cutout pixels inside the diamond.
    sample_bark = tga_matched[80:220, 15:155]
    if cap_mask.any() and sample_bark.shape[0] > 0 and sample_bark.shape[1] > 0:
        cy0, cy1 = 400, 540
        cx0, cx1 = 800, 975
        patch = resize_bilinear(sample_bark, cy1 - cy0, cx1 - cx0)
        patch_canvas = np.zeros_like(out)
        patch_canvas[cy0:cy1, cx0:cx1] = patch
        patch_canvas[..., 3] = 1.0
        patch_canvas = tone_match_oklab(patch_canvas, leg_up, mask=cap_mask)
        out[cap_mask] = patch_canvas[cap_mask]

    # Note: mid-right bare winter branch and bottom-left oak canopy cluster remain untouched from `cur`.
    return bfs_dilate_rgb(out, alpha_thresh=0.75, max_dist=16)


def make_sheet(name: str, leg: np.ndarray, cur: np.ndarray, comp: np.ndarray, out_path: Path) -> None:
    size = 512
    pad = 8
    bg = np.array([0.29, 0.42, 0.26], dtype=np.float32)  # forest green backdrop to expose white halos
    panels = []
    for img in (leg, cur, comp):
        resized = resize_bilinear(img, size, size)
        a = resized[..., 3:4]
        comp_rgb = resized[..., :3] * a + bg * (1.0 - a)
        panels.append(np.clip(np.rint(comp_rgb * 255.0), 0, 255).astype(np.uint8))
    sheet = np.full((size + pad * 2, size * 3 + pad * 4, 3), 30, dtype=np.uint8)
    for i, p in enumerate(panels):
        x0 = pad + i * (size + pad)
        sheet[pad : pad + size, x0 : x0 + size] = p
    write_rgb_png(out_path, sheet)
    print(f"[composite_foliage] Sheet wrote {out_path.name} for {name}")


def count_white_edge(rgba: np.ndarray) -> int:
    a = rgba[..., 3]
    r, g, b = rgba[..., 0], rgba[..., 1], rgba[..., 2]
    edge = (a > 0.05) & (a < 0.90)
    white = (r > 0.86) & (g > 0.86) & (b > 0.86)
    return int((edge & white).sum())


def main() -> None:
    args = parse_args()
    repo_root = Path(__file__).resolve().parents[2]
    tga_dir = Path(args.tga_dir)
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    sheet_dir = Path(args.sheet_dir) if args.sheet_dir else None
    if sheet_dir:
        sheet_dir.mkdir(parents=True, exist_ok=True)

    with tempfile.TemporaryDirectory() as td:
        tmp = Path(td)
        jobs = (
            ("viking_plants", composite_viking_plants),
            ("trees", composite_trees),
            ("viking_trees", composite_viking_trees),
        )
        for name, fn in jobs:
            tga = load_rgba_topdown(tga_dir / f"{name}.tga")
            cur = load_rgba_topdown(repo_root / f"assets/textures/models/{name}.png")
            leg = load_git_rgba(repo_root, args.legacy_ref, f"assets/textures/models/{name}.png", tmp)
            comp = fn(tga, cur, leg)
            out_path = out_dir / f"{name}.png"
            write_rgba_png(out_path, comp)
            we = count_white_edge(comp)
            print(f"[composite_foliage] WROTE {out_path.name} ({comp.shape[1]}x{comp.shape[0]}) whiteEdge={we}")
            if sheet_dir:
                make_sheet(name, leg, cur, comp, sheet_dir / f"sheet_{name}.png")


if __name__ == "__main__":
    main()
