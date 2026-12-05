# MobileStudio Python 통합 아키텍처

## 요약

| APK | 크기 | 포함 |
|---|---|---|
| `MobileStudio.apk` (editor flavor) | ~277MB | Python **엔진 최소 번들** → 순수 Python wheel을 런타임 pip 설치 |
| `MobileStudio:Python.apk` (python flavor) | ~620MB | 엔진 + 과학 wheel 네이티브/사이트 패키지 전부 |

## 왜 이 구조인가 (W^X 제약)

- targetSdk 29+ 앱은 **쓰기 가능한 저장소(filesDir)의 .so를 dlopen/exec 불가** (Android 보안정책).
- .so는 APK 설치 시점에 시스템이 추출하는 `nativeLibraryDir`에서만 로드 가능.
- 따라서:
  - **인터프리터 엔진** (libpython3.13.so, libpyexec.so, 표준라이브러리 확장 69개, libssl/crypto/sqlite)
    → 메인 APK jniLibs (약 +25MB). pip 자체가 `_ssl`을 필요로 하므로 "pip으로 나중에 받기" 불가 (닭-달걀).
  - **순수 Python 패키지** (requests, rich, sympy…) → 런타임 `pip install` → filesDir. .py라 W^X 무관. ✅
  - **네이티브 과학 패키지** (numpy, scipy, pandas, opencv…) → 네이티브 .so는 APK에만 가능 →
    선택 설치형 **MobileStudio:Python APK**로 분리.

## 파일 지도

```
app/src/main/
├── assets/mobilestudio-python.zip        # stdlib(.py) + pip/setuptools/wheel/certifi
│                                         # + sitecustomize.py + ms_ext_hook.py(매니페스트内장)
│                                         # + pip.conf  (7.5MB)
├── jniLibs/arm64-v8a/
│   ├── libpython3.13.so                  # CPython 3.13 (ARM64)
│   ├── libpyexec.so                      # python3.13 실행 스텁 (lib*.so 명명 필수)
│   ├── libssl_python.so                  # OpenSSL 3.5.4 (직접 크로스빌드, no-comp 제거)
│   ├── libcrypto_python.so
│   ├── libsqlite3_python.so              # SQLite 3.54.1 amalgamation 크로스빌드
│   └── libms00NN_<모듈>.so               # lib-dynload 표준라이브러리 확장 69개 (매니페스트 매핑)
└── java/com/aide/mobilestudio/python/
    ├── PyBridge.java                     # 번들 추출 + 환경설정 + libpyexec 스폰
    └── PythonPackageManagerActivity.kt   # 패키지 검색/설치 UI (+ 네이티브 패키지 안내)

app/src/python/                           # python flavor (MobileStudio:Python)
├── assets/mobilestudio-science.zip       # 전체 site-packages 오버레이 (79.6MB)
├── jniLibs/arm64-v8a/                    # 과학 wheel 네이티브 .so (332MB) — .gitignore됨
├── res/                                  # MobileStudio:Python 라벨 + 아이콘(2.png)
└── (main 소스셋 상속)

tools/build_bundles.py                    # 위 번들 전부 생성하는 빌더
```

## ms_ext_hook 동작

`sitecustomize.py`가 기동 시 `ms_ext_hook`를 임포트 → `sys.meta_path` 말미에 finder 추가.
`import numpy` → PathFinder가 filesDir에서 .so 못 찾음 → NativeExtFinder가
`MS_NATIVE_LIB_DIR/libmsXXXX_*.so` 로딩. 매니페스트에 없거나 .so가 이 빌드에 없으면 건너뛰므로
**하나의 매니페스트(441모듈)를 두 flavor가 공유** (editor는 네이티브 항목 스킵).

## 빌드

```bash
# 1. 번들 생성 (jniLibs + zip 2종) — wheel 캐시 /tmp/ms-python-bundle/wheels 재사용
python3 tools/build_bundles.py

# 2. OpenSSL/SQLite 재빌드가 필요한 경우 (src: /tmp/ms-oss/)
#    openssl: android-arm64 shared API28, no-tests  (no-comp 금지 — _ssl이 COMP_* 참조)
#    sqlite : amalgamation -Wl,-soname,libsqlite3_python.so
#    patchelf --set-soname lib{ssl,crypto}_python.so + replace-needed

# 3. APK
./gradlew :app:assembleEditorDebug :app:assemblePythonDebug
# → app/build/outputs/apk/{editor,python}/debug/
```

## adb 실기기 테스트

```bash
adb install -r app/build/outputs/apk/editor/debug/app-editor-debug.apk
adb logcat -c
adb shell am start -n com.aide.mobilestudio/.python.PythonPackageManagerActivity
sleep 30 && adb logcat -d | grep MS_PY      # → "smoke ok=true ... MS_SMOKE 3.13.x OpenSSL..."
```

수동 end-to-end (pip 설치 포함):

```bash
NATIVE=$(adb shell pm path com.aide.mobilestudio | sed 's/package://;s|/base.apk||')/lib/arm64
adb push /tmp/ms-oss/pytest.sh /data/local/tmp/   # PYTHONHOME/MS_NATIVE_LIB_DIR 세팅 스크립트
adb shell run-as com.aide.mobilestudio sh /data/local/tmp/pytest.sh /data/local/tmp/t2.py
# t2.py: pip install six → import six  (순수 wheel 종단 검증)
```

## 사용자 UX

- 순수 패키지: 좌측 레일 🐍 → 검색 → Install (백그라운드 pip)
- 네이티브 패키지(numpy 등): 설치 전 index에서 `android_28_arm64_v8a` wheel 확인 →
  없으면 "MobileStudio:Python 설치 안내" 다이얼로그 (다운로드 링크)
- 프로젝트 실행: `ProjectKind.PYTHON` → `MainActivity.runPythonProject()` (진행 중)
