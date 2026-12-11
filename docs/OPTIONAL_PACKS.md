# Optional packs and Lite builds

MobileStudio now has four normal app variants:

| Variant | Bundle id | Included by default | Purpose |
|---|---|---|---|
| `editorFull` | `com.aide.mobilestudio` | LayoutLib | Standard Android IDE |
| `editorLite` | `com.aide.mobilestudio.lite` | no LayoutLib assets | Smaller Android IDE; LayoutLib can be downloaded/imported |
| `pythonFull` | `com.aide.mobilestudio.python` | LayoutLib + Python science wheels | Complete Python/native-wheel package |
| `pythonLite` | `com.aide.mobilestudio.python.lite` | core Python, no science wheels/zip | Smaller Python package |

## Optional payloads

- **LayoutLib**
  - `editorFull` / `pythonFull`: bundled under `app/src/full/assets/layoutlib/`.
  - `editorLite` / `pythonLite`: not bundled. `LayoutLibImporter` provides the
    managed Google runtime download and Android Studio ZIP import path.
- **Python science wheels**
  - `pythonFull`: bundled under `app/src/python-science/`.
  - `pythonLite` / editor variants: not bundled. Python Package Manager shows
    the optional pack status and points to the MobileStudio release page when a
    native wheel is needed.
- **Large AI/local runtimes**
  - llama.cpp and model downloads remain on-demand in AI Workspace.

`BuildConfig.OPTIONAL_LAYOUTLIB` and `BuildConfig.OPTIONAL_SCIENCE` mark whether
a variant intentionally omits the payload, so UI can distinguish “missing”
from “not applicable”.

## Useful tasks

```bash
./gradlew :app:assembleEditorLiteDebug
./gradlew :app:assemblePythonLiteDebug
./gradlew :app:assembleEditorFullDebug
./gradlew :app:assemblePythonFullDebug
```

Full variants remain the offline-first download; Lite variants are intended for
faster install and smaller storage footprint.
