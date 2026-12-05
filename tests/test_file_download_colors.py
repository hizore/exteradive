"""Keep the file's themed icon color throughout a download."""
import subprocess
from pathlib import Path


COMPONENTS = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/java/org/telegram/ui/Components"


def test_file_download_keeps_themed_icon_color_when_cell_is_reused(tmp_path):
    radial = (COMPONENTS / "RadialProgress2.java").read_text(encoding="utf-8")
    drawable = (COMPONENTS / "MediaActionDrawable.java").read_text(encoding="utf-8")
    start = radial.index("public void setOeDownloadingCircleHidden(")
    setter = radial[start:radial.index("\n    }", start) + len("\n    }")]
    circle_hidden = next(line for line in radial.splitlines() if "boolean oeDownloadingCircleHidden =" in line)
    override_color = next(line for line in drawable.splitlines() if "boolean oeOverrideLoadingColor =" in line)

    path = tmp_path / "FileDownloadColorsTest.java"
    path.write_text(f"""
class FileDownloadColorsTest {{
    static class Drawable {{
        {override_color}
    }}
    final Drawable mediaActionDrawable = new Drawable();
    {circle_hidden}
    {setter}

    public static void main(String[] args) {{
        FileDownloadColorsTest progress = new FileDownloadColorsTest();
        for (boolean hidden : new boolean[] {{true, false, false, true, false}}) {{
            progress.setOeDownloadingCircleHidden(hidden);
            if (progress.oeDownloadingCircleHidden != hidden || progress.mediaActionDrawable.oeOverrideLoadingColor != hidden) {{
                throw new AssertionError(hidden ? "Photo/video lost its contrast color" : "File's themed icon color was overridden");
            }}
        }}
    }}
}}
""", encoding="utf-8")
    result = subprocess.run(["java", str(path)], capture_output=True, text=True)
    assert result.returncode == 0, result.stdout + result.stderr
