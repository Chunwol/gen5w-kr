# 빌드와 릴리스

사용자는 [Releases](https://github.com/Chunwol/gen5w-kr/releases)에서 범용판 USB 묶음 `gen5w-kr-usb.zip`을 받습니다.

## 작업 순서

모든 변경은 아래 순서로 진행합니다. `main`에 직접 커밋하지 않습니다.

1. **이슈:** 문제·근거(로그 시각, 순정 코드 위치)·할 일을 이슈로 적습니다. 실차 로그의 개인정보(MAC, 폰 이름)는 가립니다.
2. **브랜치:** `main`에서 `fix/<이슈번호>-<요약>`, `feat/...`, `docs/...` 브랜치를 만듭니다. 릴리스 준비는 `release/<버전>`입니다.
3. **PR:** 본문에 `Closes #번호`, 바뀐 점, 시험 결과(실행한 시험과 결과), 실차 확인 여부를 적습니다. 실차 미확인이면 그렇게 적습니다.
4. **병합:** 시험이 통과한 PR만 `main`에 병합하고 브랜치를 지웁니다.
5. **릴리스:** 버전을 올린 커밋(`app/AndroidManifest.xml`, `tools/portable/NEMESIS.data`, `CHANGELOG.md`, `tools/portable/usb/USB사용안내.txt`)이 `main`에 들어간 뒤, 그 커밋으로 빌드한 범용판을 [릴리스 스크립트](#릴리스-등록)로 올립니다.

## 빌드 환경

JDK 17, Python 3.12, Android SDK 36, build-tools 36.0.0, NDK 27.2.12479018, mksh, GCC, QEMU를 사용합니다.

소스가 모두 커밋된 깨끗한 checkout에서 실행합니다.

```sh
bash tools/build-all.sh
```

위 명령은 예전 통합본(기본형·동글형) 빌드이며 지금은 배포하지 않습니다.

범용판은 스크립트 하나로 만듭니다(단계별 인자는 [범용판 구조와 빌드](portable-candidate.md)).

```sh
export JAVA_HOME=<JDK> GEN5W_STOCK_SYSTEM=<비공개 순정 /system 사본>
tools/release/build-portable.sh .build/<새 폴더>
```

스크립트는 `HEAD`를 임시 worktree로 새로 꺼내 `tools/audio/build.py`를 포함한 모든 도구를 다시 컴파일합니다. 작업 폴더에 남은 옛 빌드 결과물은 들어갈 수 없습니다. 빌드 입력에 차량에서 얻은 비공개 자료가 필요해 CI에서는 만들지 않고 개발 PC에서 만듭니다. 결과는 `gen5w.kr.portable-<버전>.zip`입니다.

## CI

`main` 변경, PR, Actions 수동 실행에서 전체 빌드와 셸·JVM·ARM·산출물 검사를 실행합니다. 검사는 서로 독립인 여섯 작업(`artifacts`, `unit`, `serial`, `portable`, `parallel-1`, `parallel-2`)으로 나눠 동시에 돌립니다. 한 작업이 실패해도 나머지는 끝까지 실행하고, 시험마다 걸린 시간이 로그에 바로 찍힙니다. 시험 하나의 제한 시간은 600초(`TEST_TIMEOUT`)입니다. 로컬에서는 `bash tests/run-shell.sh portable`처럼 한 부분만, `bash tests/run.sh python java`처럼 묶음만 돌릴 수 있습니다. README·기여·보안 안내만 바뀌면 생략합니다. 설치 ZIP에 포함되는 문서 변경은 새 빌드에 반영합니다. 같은 브랜치의 이전 실행은 취소합니다.

CI에는 제조사 파일, 개인 차량 정보나 영구 서명 키를 넣지 않습니다. APK는 실행마다 임시 키로 서명합니다. 검증 항목은 [검증 범위](validation.md)를 참고하세요.

## 릴리스 등록

`main`을 체크아웃해 릴리스 커밋에 맞춘 뒤 실행합니다.

```sh
tools/release/publish-portable.sh <경로>/gen5w-kr-dongle-gpl-source.tar.xz
```

패키지는 이 스크립트가 `build-portable.sh`로 직접 빌드합니다. 미리 만든 ZIP은 받지 않습니다.

스크립트는 다음을 확인한 뒤에만 올립니다.

- 현재 브랜치가 `main`이고 `origin/main`과 같으며 추적 파일 변경이 없을 것
- `NEMESIS.data`·`AndroidManifest.xml`의 버전이 같고 `CHANGELOG.md`에 그 버전 절이 있을 것
- GPL 소스 묶음의 SHA256이 `tools/usb-wifi/gpl-source.sha256`과 같을 것
- 같은 태그가 없을 것
- 패키지가 변경 없는 `HEAD`에서 만들어졌고, 소리 패치 도구가 현재 레시피와 맞을 것
- 직전 릴리스와 달라진 실행 파일(`bin/`, `dalvik/`, `app/`, `dongle/`)마다 해당 소스의 변경이 있을 것. 소스 변경 없이 달라졌으면 멈춥니다. 직접 확인한 파일만 `--accept <파일>`로 통과시키고 이유를 PR에 적습니다.

마지막 두 검사는 v0.3.172~v0.3.174에 11월에 빌드한 `audio-patch`가 들어가 CarPlay 소리가 아이폰에서 난 일(#15) 뒤에 넣었습니다.

올리는 파일은 `gen5w-kr-usb.zip`(USB 묶음: `NEMESIS.data`, `NEMESIS.sh`, 패키지, md5, 안내문), `gen5w.kr.portable.zip`, `gen5w-kr-source.zip`(`git archive`), `gen5w-kr-dongle-gpl-source.tar.xz`, `RELEASE-SHA256SUMS`입니다. 릴리스 노트는 CHANGELOG의 해당 버전 절로 만듭니다. 이름이 버전마다 같아 README의 `releases/latest/download/gen5w-kr-usb.zip` 링크가 항상 최신을 가리킵니다. 먼저 확인하려면 마지막 인자로 `--draft`를 줍니다.

기존 태그와 배포 파일은 덮어쓰지 않습니다. 내용을 바꿀 때는 새 버전을 냅니다.

`.github/workflows/release.yml`(Publish release)은 예전 통합본용이라 쓰지 않습니다. `Build and verify` CI는 `main` 변경마다 공개 소스 시험을 돌립니다.
