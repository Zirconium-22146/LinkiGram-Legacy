#!/usr/bin/env python3
"""Compile and raster-test the production lens (pip install skia-python numpy).

This checks SkSL, not Android's RuntimeShader/RenderNode integration. Use CI
for the APK and a device for AGSL compatibility and animation/performance.
"""
import argparse
from pathlib import Path

import numpy as np
import skia


ROOT = Path(__file__).resolve().parents[1]
SHADER = ROOT / "TMessagesProj/src/main/res/raw/main_tabs_glass_shader.agsl"
DRAG_SHADER = SHADER.with_name("tab_capsule_drag_lens.agsl")


def render(effect, scale=1, dark=True, position=0.5, press=0.0,
           intensity=1.0, asymmetric=False, tint_override=None, flat=None, material=SHADER):
    width, height = 384 // scale, 128 // scale
    y, x = np.mgrid[:height, :width]
    grid = ((x * scale // 12) % 2) ^ ((y * scale // 12) % 2)
    pixels = np.empty((height, width, 4), dtype=np.uint8)
    pixels[..., 0] = np.where(grid, 235, 45)
    pixels[..., 1] = np.where(grid, 100, 165)
    pixels[..., 2] = np.where(grid, 60, 230)
    if flat is not None:
        pixels[..., :3] = flat
    pixels[..., 3] = 255
    image = skia.Image.fromarray(pixels, colorType=skia.kRGBA_8888_ColorType)
    builder = skia.RuntimeShaderBuilder(effect)
    builder.setChild("img", image.makeShader(skia.TileMode.kClamp, skia.TileMode.kClamp))
    alpha = 0.30 if dark else 0.24
    tint = (0.08, 0.09, 0.12) if dark else (0.96, 0.97, 1.0)
    uniforms = {
        "resolution": [float(width), float(height)],
        "center": [width / 2.0, height / 2.0],
        "size": [168.0 / scale, 36.0 / scale],
        "radius": [v / scale for v in ((12, 22, 30, 36) if asymmetric else (36,) * 4)],
        "thickness": 12.0 / scale,
        "refract_index": 1.5,
        "refract_intensity": float(intensity),
        "foreground_color_premultiplied": [v * alpha for v in tint] + [alpha],
        "light_position": float(position),
        "press_progress": float(press),
    }
    if material != SHADER:
        for name in ("resolution", "light_position", "press_progress"):
            del uniforms[name]
    if material.stem == "liquid_glass_arrow_shader":
        uniforms.update(arrow=[8.0, 2.0, 2.0, 24.0], arrow_axis=[0.0, -36.0, 0.0, -1.0])
    if tint_override is not None:
        uniforms["foreground_color_premultiplied"] = tint_override
    for name, value in uniforms.items():
        builder.setUniform(name, value)
    info = skia.ImageInfo.Make(width, height, skia.kRGBA_F32_ColorType, skia.kPremul_AlphaType)
    surface = skia.Surface.MakeRaster(info)
    surface.getCanvas().drawPaint(skia.Paint(Shader=builder.makeShader()))
    output = surface.makeImageSnapshot().toarray(colorType=skia.kRGBA_F32_ColorType)
    assert np.isfinite(output).all(), "Non-finite shader output"
    assert output[..., :3].min() >= 0.0 and output[..., :3].max() <= 1.0
    # The owning Android RenderNode clips the material to the panel outline.
    # The shader itself carries the recorded backdrop through the whole node.
    half_w, half_h = uniforms["size"]
    inside = output[int(height / 2) - int(half_h * 0.5):int(height / 2) + int(half_h * 0.5),
                    int(width / 2) - int(half_w * 0.5):int(width / 2) + int(half_w * 0.5), 3]
    assert np.allclose(inside, 1.0), "Lens must cover the opaque page capture"
    return output


def check_drag_center():
    effect = skia.RuntimeEffect.MakeForShader(DRAG_SHADER.read_text())
    width, height, half_w, half_h = 384, 128, 56, 32
    count = 0
    for x in (half_w, width // 2, width - half_w):
        for color in (skia.ColorTRANSPARENT, skia.ColorBLACK,
                      skia.ColorSetARGB(96, 20, 30, 40), skia.ColorWHITE):
            background = skia.Surface(width, height)
            background.getCanvas().clear(color)
            builder = skia.RuntimeShaderBuilder(effect)
            builder.setChild("img", background.makeImageSnapshot().makeShader(
                skia.TileMode.kClamp, skia.TileMode.kClamp))
            builder.setUniform("center", [float(x), height / 2.0])
            builder.setUniform("half_size", [float(half_w), float(half_h)])
            builder.setUniform("scene_size", [float(width), float(height)])
            builder.setUniform("density", 1.0)
            builder.setUniform("lift", 1.0)
            builder.setUniform("dark_theme", float(x == width // 2))
            result = skia.Surface(width, height)
            result.getCanvas().drawPaint(skia.Paint(Shader=builder.makeShader()))
            pixels = result.makeImageSnapshot().toarray()
            center = pixels[55:73, x - 16:x + 16]
            assert np.all(np.abs(center[..., 3].astype(int) - skia.ColorGetA(color)) <= 1), \
                "The lift must preserve backdrop coverage inside the capsule"
            assert pixels[0, 0, 3] <= 1, "The lens has to leave the scene outside the capsule alone"
            assert pixels[90:110, x, 3].max() > 0, "Missing drag shadow"
            if color in (skia.ColorWHITE, skia.ColorBLACK):
                assert int(pixels[49, x, 0]) - int(pixels[79, x, 0]) >= 8, "Flat lifted face"
            count += 1
    return count


def check_drag_warp_and_gap():
    effect = skia.RuntimeEffect.MakeForShader(DRAG_SHADER.read_text())
    width, height = 256, 112

    def render_scene(stripes, dark, lift):
        image = skia.Image.fromarray(stripes, colorType=skia.kRGBA_8888_ColorType)
        builder = skia.RuntimeShaderBuilder(effect)
        builder.setChild("img", image.makeShader(skia.TileMode.kClamp, skia.TileMode.kClamp))
        for name, value in {
            "center": [128.0, 56.0], "half_size": [72.0, 32.0],
            "scene_size": [float(width), float(height)], "density": 1.0,
            "lift": lift, "dark_theme": float(dark),
        }.items():
            builder.setUniform(name, value)
        info = skia.ImageInfo.Make(width, height, skia.kRGBA_F32_ColorType, skia.kPremul_AlphaType)
        surface = skia.Surface.MakeRaster(info)
        surface.getCanvas().drawPaint(skia.Paint(Shader=builder.makeShader()))
        return surface.makeImageSnapshot().toarray(colorType=skia.kRGBA_F32_ColorType)

    pixels = np.empty((height, width, 4), dtype=np.uint8)
    pixels[:, :] = (219, 51, 45, 255)
    pixels[:, 150:] = (39, 108, 228, 255)
    for dark in (False, True):
        output = render_scene(pixels, dark, 1.0)
        # The convex centre samples inward, moving the blue boundary to the right.
        assert output[56, 151, 0] > output[56, 151, 2], "Lifted lens does not move the colour boundary"
        assert output[56, 158, 2] > output[56, 158, 0], "Lifted lens no longer samples both sides"
        assert render_scene(pixels, dark, 0.0)[56, 151, 3] == 0.0, "Released lens still covers the scene"

        with_gap = pixels.copy()
        with_gap[:, 146:151] = 0
        output = render_scene(with_gap, dark, 1.0)
        assert output[56, 152, 3] > 0.99, "An empty warped tap lost coverage despite a valid local pixel"
        assert output[56, 152, 2] > output[56, 152, 0], "An empty warped tap did not recover the local colour"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--preview", type=Path, help="Optional PNG of the actual Skia render")
    args = parser.parse_args()
    effect = skia.RuntimeEffect.MakeForShader(SHADER.read_text())
    count = 0
    for scale in (1, 2, 4, 8):
        for dark in (False, True):
            for position in (0.0, 0.5, 1.0):
                for press in (0.0, 1.0):
                    render(effect, scale, dark, position, press, asymmetric=True)
                    count += 1
    for material in (SHADER, SHADER.with_name("liquid_glass_shader.agsl"),
                     SHADER.with_name("liquid_glass_arrow_shader.agsl")):
        shader = skia.RuntimeEffect.MakeForShader(material.read_text())
        for dark, gray in ((True, 20), (False, 238)):
            panel = render(shader, dark=dark, flat=gray, material=material)
            # Probe inside the bevel. A constant tint on a uniform capture has zero contrast.
            assert panel[47, 192, 0] - panel[81, 192, 0] > 0.035, material.name
            warped = render(shader, dark=dark, material=material)
            straight = render(shader, dark=dark, intensity=0.0, material=material)
            assert np.abs(warped[44:55, 120:260] - straight[44:55, 120:260]).max() > 0.05
    idle = render(effect)
    pressed = render(effect, press=1.0)
    moved = render(effect, position=0.0)
    plain = render(effect, intensity=0.0)
    assert np.abs(idle - pressed).max() > 0.005, "Press light is inactive"
    assert np.abs(idle - moved).max() > 0.005, "Moving light is inactive"
    assert np.abs(idle - plain).max() > 0.05, "Lens distortion is inactive"
    assert np.abs(idle[44:55, 120:260] - plain[44:55, 120:260]).max() > 0.05, \
        "Only the bevel refracts; the centre still samples an unwarped scene"
    for tint in ([0.0, 0.0, 0.0, 0.0], [0.0, 0.0, 0.0, 1.0], [1.0, 1.0, 1.0, 1.0]):
        render(effect, tint_override=tint)
    if args.preview:
        rgba = (idle * 255).round().astype(np.uint8)
        image = skia.Image.fromarray(rgba, colorType=skia.kRGBA_8888_ColorType)
        image.save(str(args.preview), skia.kPNG)
    print(f"PASS: SkSL compiled; {count} theme/scale/light/press renders; tint extremes; active lens and lighting")
    check_drag_warp_and_gap()
    print("PASS: displaced colour boundary, transparent tap recovery and release in both themes")
    print(f"PASS: {check_drag_center()} drag renders; premultiplied backdrop coverage, clipping and shadow")


if __name__ == "__main__":
    main()
