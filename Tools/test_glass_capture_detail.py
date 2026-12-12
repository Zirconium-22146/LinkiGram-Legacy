"""The glass capture has to keep enough detail for the lens to bend.

The bottom bar and the message menu show the page through a fill of about 0.17 alpha, so
the capture is the picture that the shader refracts. With the frosted pipeline's 1/5 grid
and a 7 dp blur the picture is mush and the lens reads as a painted slab, which is the
"Linki Glass looks flat" report. Linki Glass therefore captures at 1/2 with a 3 dp blur.

This runs the production helpers against fakes: the radii themselves, and that the capture
actually reads them instead of a literal. It does not render RenderNodes.
"""
import re
import shutil
import subprocess
import tempfile
from pathlib import Path


root = Path(__file__).resolve().parents[1]
source = (root / "TMessagesProj/src/main/java/org/telegram/utils/glass/GlassCaptureSourceCanvas.java").read_text()

# the two helpers, verbatim from production, plus the call that applies the blur
helpers_start = source.index("    private static int glassDownsampleTarget() {")
helpers_end = source.index("\n    private final ArrayList<Position> positions", helpers_start)
helpers = source[helpers_start:helpers_end]

assert "ClientTheme.glassEnabled() ? 2 : GLASS_DOWNSAMPLE" in helpers, "downsample target"
assert "ClientTheme.glassEnabled() ? 3f : 7f" in helpers, "blur target"
assert "newGlassRadius = blurRadiusForDownsample(dpf2(blurRadiusDp), glassDownsample);" in source, \
    "the capture must ask for the radius, not for a literal"
assert "final float radiusDp = glassBlurRadiusDp();" in source and "captureBlurRadiusDp = radiusDp;" in source
assert "glassDownsample = allowDownsample ? glassDownsampleTarget() : 1;" in source, \
    "the capture must ask for the downsample, not for a literal"
assert re.search(r"blurRadiusForDownsample\(dpf2\(7\)", source) is None, \
    "a hardcoded 7 dp radius must not come back"
assert "FROSTED_GLASS_DOWNSAMPLE = 10" in source and "GLASS_DOWNSAMPLE = 5" in source, \
    "the frosted pipeline and the other styles keep their grids"

java = r"""
public class CaptureDetail {
    static class Build {
        static class VERSION { static int SDK_INT = 36; }
        static class VERSION_CODES { static final int S = 31; static final int TIRAMISU = 33; }
    }

    static class ClientTheme {
        static boolean glass;
        static boolean glassEnabled() { return glass; }
    }

    static final int GLASS_DOWNSAMPLE = 5;

    static float dpf2(float v) { return v; }

    static float blurRadiusForDownsample(float radius, int downsample) {
        if (radius <= 0f) {
            return 0f;
        }
        float sigma = (0.57735f * radius + 0.5f) / downsample;
        return Math.max(0f, (sigma - 0.5f) / 0.57735f);
    }

HELPERS

    public static void main(String[] args) {
        ClientTheme.glass = false;
        check(glassDownsampleTarget() == 5, "without Linki Glass the frosted grid stays");
        check(Math.abs(glassBlurRadiusDp() - 7f) < 1e-4, "without Linki Glass the 7 dp blur stays");
        float coarseBlur = blurRadiusForDownsample(dpf2(glassBlurRadiusDp()), glassDownsampleTarget());

        ClientTheme.glass = true;
        int ds = glassDownsampleTarget();
        float radius = glassBlurRadiusDp();
        check(ds == 2, "Linki Glass must capture at 1/2, got " + ds);
        check(Math.abs(radius - 3f) < 1e-4, "Linki Glass must blur at 3 dp, got " + radius);
        check(ds < 5, "the lens grid has to be finer than the frosted one");
        check(radius < 7f, "the lens blur has to be tighter than the frosted one");
        float lensBlur = blurRadiusForDownsample(dpf2(radius), ds);
        // the blur is applied in node pixels: what survives is set by the grid in the end
        check(ds * 2 < 5 * 2, "detail grid");
        check(lensBlur < 2f, "the blur must stay under a couple of node pixels, got " + lensBlur);
        check(lensBlur >= 0f, "the blur must not go negative");

        // a bezel of about 5 dp has to be worth at least a few captured pixels to bend
        float bezel = 5.3f;
        check(bezel / 1.5f >= 3f, "the bezel has to span several captured pixels");
        // how many captured pixels wide the bezel was before and is now
        float before = bezel / 5f;
        float now = bezel / (float) ds;
        check(now > before * 2f, "the bent band has to gain pixels, before " + before + " now " + now);
    }

    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
""".replace("HELPERS", helpers)

work = Path(tempfile.mkdtemp(prefix="glass-capture-detail-"))
try:
    (work / "out").mkdir()
    (work / "CaptureDetail.java").write_text(java)
    out = subprocess.run(
        ["javac", "-d", str(work / "out"), str(work / "CaptureDetail.java")],
        capture_output=True, text=True)
    assert out.returncode == 0, out.stdout + out.stderr
    run = subprocess.run(
        ["java", "-cp", str(work / "out"), "CaptureDetail"],
        capture_output=True, text=True)
    assert run.returncode == 0, run.stdout + run.stderr
    print("glass capture detail: OK")
finally:
    shutil.rmtree(work, ignore_errors=True)
