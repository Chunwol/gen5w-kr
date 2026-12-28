<div align="center">

# 🚗 Gen5W KR

**한국 내수용 현대·기아·제네시스 Gen5W 내비게이션을 위한 비공식 오픈소스 프로젝트**

무선 CarPlay·Android Auto를 켜고, 폰 길안내를 순정 계기판과 HUD에 띄웁니다.

[![Release](https://img.shields.io/github/v/release/Chunwol/gen5w-kr?label=release&color=2ea44f)](https://github.com/Chunwol/gen5w-kr/releases/latest)
[![GitHub Stars](https://img.shields.io/github/stars/Chunwol/gen5w-kr?style=social)](https://github.com/Chunwol/gen5w-kr/stargazers)
[![License: GPL-3.0-only](https://img.shields.io/badge/license-GPL--3.0--only-blue)](LICENSE)
![Firmware](https://img.shields.io/badge/firmware-V039.001.260902-informational)
![CarPlay HUD](https://img.shields.io/badge/CarPlay%20HUD-%EC%8B%A4%EC%B0%A8%20%ED%99%95%EC%9D%B8-2ea44f)
![Android Auto](https://img.shields.io/badge/%EB%AC%B4%EC%84%A0%20AA-%EC%8B%9C%ED%97%98%20%EC%A4%91-orange)

[📖 설치 가이드](docs/beginner-guide.md) · [🚘 지원 차량](docs/porting.md) · [✅ 설치 결과 알려주기](https://github.com/Chunwol/gen5w-kr/issues/new?template=result.yml) · [🐞 문제 신고](https://github.com/Chunwol/gen5w-kr/issues/new/choose) · [⭐ 스타 누르기](https://github.com/Chunwol/gen5w-kr/stargazers) · [💖 개발 후원](https://github.com/sponsors/Chunwol)

</div>

## 🔧 차에서 무엇을 바꾸나요?

**부트로더·커널·boot/recovery 파티션·zygote(`app_process`)는 건드리지 않습니다.** 공식 업데이트 경로와 MICOM·CAN도 건드리지 않고, 블록 장치에 직접 쓰지 않습니다. 부팅할 때 실행되는 순정 파일 중에는 `qb_runtime.sh`와 `build.prop` 두 곳에만 줄을 더합니다. 두 곳 모두 우리 파일이 없으면 순정과 똑같이 동작합니다(아래 표).

설치기는 차에 있는 순정 파일을 검사해 **아래 목록 안의 파일만** 바꿉니다. 바꾸기 전에 순정 원본을 차 안에 그대로 보관하고, 제거할 때 그 원본으로 되돌립니다. 순정 파일이 예상한 모양이 아니면 그 기능만 건너뛰거나 설치를 멈춥니다.

| 바꾸는 파일 (`/system`) | 이유 |
|---|---|
| `app/Iap2ServerApp.odex`, `lib/libiap2session.so` | CarPlay 블루투스 시작, 차선 안내 수신 |
| `app/HKMC_DiPO.odex`, `app/HKMC_GPM.odex`, `lib/libautoreceiver_infobank.so` | 무선 CarPlay·Android Auto 연결, 길안내 전달 |
| `app/HKMC_WifiSettings.odex` | 무선 연결용 Wi-Fi(AP) 제어 |
| `lib/libCarPlayAudio.so` | CarPlay 오디오 형식 |
| `etc/permissions/*.xml` (무선 CarPlay·AA·핫스팟·Wi-Fi 기능 선언), `featurexml.cfg` | 순정 무선 기능 켜기 |
| `build.prop` | 순정 앱 4개(DiPO, Google 프로젝션, 내비, 폰 프로젝션)를 우리 시작 스크립트를 거쳐 실행하는 `wrap.*` 줄. 스크립트가 없으면 순정 그대로 실행 |
| `etc/qb_runtime.sh` | 부팅 중 순정 스크립트에 **한 줄** 추가: 이상 부팅을 감지해 자동 적용을 멈추는 감시기를 백그라운드로 띄움. 부팅은 이 줄을 기다리지 않고, 감시기 파일이 없으면 아무것도 하지 않음 |
| `wifi/bcmdhd.ko` | **USB Wi-Fi 동글을 쓸 때만.** 내장 Wi-Fi 모듈 자리에 동글 연결 모듈 |

그 밖에 NEMESIS 앱 폴더(`/data/nemesis/apps/gen5w.kr.portable`)와 상태 폴더(`/data/local/gen5w-portable`)에 앱과 기록을 둡니다.

시스템 파일을 바꾸는 일이라 위험이 전혀 없다고는 할 수 없습니다. [설치 전 복구 준비](docs/pre-install-recovery-checklist.md)를 한 번 읽어 두세요.

## 📌 지금 상태 (v0.3.190, 2026-12-29)

기준 차량 한 대(2020 코나 하이브리드, 펌웨어 `V039.001.260902`)에서 확인한 결과입니다. 마지막 실차 주행은 v0.3.190(2026-12-28, 네이버 지도로 약 70분)이고 CarPlay는 끊기지 않았습니다. 화면 멈춤 수정은 그 주행에서 영상 공백이 생기지 않아 아직 차에서 시험되지 않았습니다. 다른 차종은 아직 결과가 없습니다.

| 기능 | 상태 |
|---|---|
| 무선 CarPlay (iPhone) | ✅ 실차 확인 — v0.3.172~0.3.174에서 소리가 아이폰에서 나던 문제는 v0.3.178에서 고쳤고, 12/23 주행에서 소리가 차로 나오는 것을 확인 |
| 계기판·HUD 길안내 — CarPlay **네이버 지도·카카오내비·티맵** | ✅ 실차 확인 |
| HUD 부가 표시 (차선, 단속 카메라·구간 단속, 어린이 보호구역, 과속방지턱, 터널, 톨게이트) | 🔸 일부 확인 — 단속 카메라 경고 유지와 지도 보정은 주행 로그로 확인, 나머지는 항목별 확인 중 (항목마다 끌 수 있음) |
| 무선 Android Auto | 🧪 시험 중 — 폰이 차에 처음 붙는 단계까지 확인, 화면 연결은 아직 실패 |
| Android Auto 계기판·HUD 길안내 | ⏳ 무선 연결 뒤 확인 예정 |
| USB Wi-Fi 동글 | ⏳ 실제 동글로 시험하지 않음 |
| NEMESIS에서 제거 | ⏳ 실차 확인 전 |

변경 내역은 [CHANGELOG](CHANGELOG.md)에 있습니다.

## ✨ 주요 기능

| | 기능 | 설명 |
|---|---|---|
| 📱 | 무선 폰 프로젝션 | 순정 무선 CarPlay·Android Auto 경로를 켜고, 연결 순서와 Wi-Fi(AP)를 관리합니다 ([연결 로직](docs/wireless-connection-logic.md)) |
| 🧭 | 계기판·HUD 길안내 | 폰 지도 앱의 회전·거리·차선 안내를 순정 아이콘 표로 바꿔 계기판과 HUD에 보냅니다 ([HUD](docs/hud.md)) |
| 🗺️ | 순정 지도 분석 | 차에 들어 있는 순정 내비 지도 자료를 자체 분석기로 직접 읽어 폰 안내를 보완합니다. 순정이 교차로마다 저장해 둔 안내 코드로 아이콘을 맞추고, 단속 카메라·구간 단속, 터널 진입, 톨게이트, 지하차도·고가차도 진입을 순정 내비처럼 HUD에 띄웁니다. 폰 앱이 보내지 않는 정보도 지도에서 찾아 표시합니다 |
| ⚙️ | 차 안 설정 화면 | Gen5W KR 앱에서 HUD 항목별 켜기·끄기, 폰 안내 우선, 상태와 진단 저장을 할 수 있습니다 ([차 안 화면](docs/in-car-ui.md)) |
| ⏱️ | 시동 주의 안내 빠른 전환 | 확인 버튼이 켜지면 순정 조건을 확인한 뒤 10초를 기다리지 않고 넘깁니다 |
| 🔕 | 블루링크 가입 안내 숨기기 | 미가입 차에서 매달 뜨는 가입 안내를 다시 띄우지 않습니다 ([안내](docs/bluelink.md)) |
| 📝 | USB 주행 로그 | USB를 꽂아 두면 연결·HUD 기록을 USB에 남깁니다 ([주행 로그](docs/drive-log.md)) |

## 📥 다운로드

[최신 릴리스](https://github.com/Chunwol/gen5w-kr/releases/latest)에서 **`gen5w-kr-usb.zip`** 하나만 받으면 됩니다.

| 파일 | 용도 |
|---|---|
| [⬇️ gen5w-kr-usb.zip](https://github.com/Chunwol/gen5w-kr/releases/latest/download/gen5w-kr-usb.zip) | **설치 USB 묶음.** 압축을 풀어 USB 맨 바깥에 복사합니다 |
| `gen5w.kr.portable.zip` | USB 묶음 안에 든 설치 패키지와 같은 파일 (확인용) |
| `gen5w-kr-source.zip` · `gen5w-kr-dongle-gpl-source.tar.xz` | 이 버전의 소스, 동글 커널 모듈의 GPL 소스 |
| `RELEASE-SHA256SUMS` | 파일 확인용 체크섬 |

예전의 점검·기본형·동글형 ZIP(`gen5w-kr-check.zip`, `gen5w-kr-standard.zip`, `gen5w-kr-dongle.zip`)은 배포를 끝냈습니다. 지금은 차에 있는 순정 파일을 그 자리에서 읽어 준비하는 **범용판 하나**만 배포합니다.

## 🛠️ 설치하기

> [!NOTE]
> 제조사의 승인이나 인증을 받은 제품이 아닙니다. 설치 실패·연결 불안정·표시 오류·복구 작업이 생길 수 있습니다. 설치 전에 [사용 전 안내](docs/notices.md)를 읽어 주세요.

처음이라면 **[설치 가이드](docs/beginner-guide.md)**를 따라 하세요. 엔지니어링 모드, NEMESIS 설치, Gen5W KR 설치, 제거까지 순서대로 설명합니다. NEMESIS가 이미 있다면:

1. **NEMESIS 1.16.7 이상**인지 확인합니다. 그보다 낮으면 설치기가 거절합니다.
2. `gen5w-kr-usb.zip`의 압축을 풀어 **안의 파일 5개**(`NEMESIS.data`, `NEMESIS.sh`, `gen5w.kr.portable.zip`, `gen5w.kr.portable.zip.md5`, `USB사용안내.txt`)를 USB 맨 바깥에 복사합니다.
3. 정차하고 차가 완전히 켜진 뒤 USB를 꽂습니다. NEMESIS가 실행할지 물으면 **예**를 누릅니다.
4. 설치가 끝나면 차가 **한 번 자동 재부팅**합니다. 결과는 USB의 `GEN5W-PORTABLE-REPORT/RESULT.txt`에 남습니다.
5. iPhone을 블루투스로 연결하면 무선 CarPlay가 시작됩니다. 지도 앱에서 **길안내를 시작**하면 계기판과 HUD에 안내가 나옵니다.

업데이트는 새 USB 묶음으로 같은 순서를 반복합니다. 설치된 버전을 알아보고 그 자리에서 바꿉니다. 제거는 NEMESIS Manager의 **My Packages → Gen5W KR - CarPlay HUD → Uninstall**입니다. 자세한 내용은 [사용 안내](docs/vehicle-use.md)를 보세요.

> [!TIP]
> **USB를 꽂아 두면 주행 로그가 남습니다.** USB 맨 바깥 `GEN5W-DRIVELOG` 폴더에 연결·HUD 기록이 쌓입니다. 끄려면 USB 맨 바깥에 빈 파일 `GEN5W-LOG-OFF`를 만드세요. 로그에는 위치가 짐작될 수 있는 길 이름이 들어가니 공개 이슈에 올리기 전에 확인해 주세요.

<details>
<summary><b>부트 안전장치와 복구의 한계</b></summary>

<br>

- 설치기는 차에 있는 순정 파일의 구조를 검사하고, 알아보지 못하면 아무것도 바꾸지 않고 멈춥니다.
- 부팅 직후 문제가 반복되면 자동 적용을 멈추는 장치가 있습니다. 다만 Android가 아예 올라오지 않는 고장은 소프트웨어로 복구할 수 없을 수 있습니다.
- USB 맨 바깥에 확장자 없는 `GEN5W-PORTABLE-RESCUE` 파일(내용 `disable-portable-v1` 한 줄)을 두고 꽂으면 자동 적용을 끕니다. 이 비상 경로는 실차에서 확인하지 않았습니다.
- PC에서 fastboot 장치가 보이는 경우에만 쓸 수 있는 [부트로더 복구 안내](docs/bootloader-recovery.md)가 따로 있습니다.

</details>

## 🚘 지원 범위

펌웨어는 V039(`V039.001.260902`)만 대상으로 합니다. 다른 버전이면 공식 업데이트로 V039를 먼저 설치하세요. 차종별 상태는 [지원 차량](docs/porting.md)에 있습니다. 지금 실차로 확인한 차는 기준 차량(2020 코나 하이브리드) 한 대입니다.

## 🔓 공개 저장소 안내

- **비공식 프로젝트입니다.** 현대자동차·기아·제네시스·현대모비스와 관계가 없고, 이들의 승인이나 지원을 받지 않습니다. 상표는 각 소유자의 것입니다([NOTICE](NOTICE.md)).
- **제조사 파일이 없습니다.** 이 저장소와 릴리스에는 제조사의 펌웨어·앱·라이브러리·키가 들어 있지 않습니다. 패치는 차량에 있는 원본 파일을 검사한 뒤 차량 안에서만 만듭니다.
- **개인정보는 올리지 마세요.** 이슈는 누구나 볼 수 있습니다. VIN·전화번호·MAC 주소·Wi-Fi 이름과 비밀번호·제조사 파일은 올리지 마세요. 주행 로그는 확인한 뒤 필요한 부분만 올려 주세요.
- **보안 문제**는 공개 이슈 대신 [보안 제보](SECURITY.md)에 적힌 비공개 경로로 알려 주세요.
- **GPL 소스 요청:** 동글 커널 모듈의 대응 소스는 각 릴리스에 있습니다. 안내된 공식 주소를 쓸 수 없게 되면 [이슈](https://github.com/Chunwol/gen5w-kr/issues)에 "GPL source request"로 요청해 주세요([라이선스와 소스](docs/licensing.md)).

## 🤝 다른 차량 지원과 참여

설치해 본 분은 결과가 좋든 나쁘든 [설치 결과 공유](https://github.com/Chunwol/gen5w-kr/issues/new?template=result.yml)로 알려 주세요. USB의 `GEN5W-PORTABLE-REPORT` 폴더(`RESULT.txt`, `LOG.txt`)를 함께 올려 주시면 원인을 찾기 쉽습니다. 올라온 결과는 [지원 차량 표](docs/porting.md)에 반영합니다.

다른 차량 지원은 [차량 지원 요청](https://github.com/Chunwol/gen5w-kr/issues/new/choose)으로 받습니다. 먼저 [기여 안내](CONTRIBUTING.md)와 [보안 제보](SECURITY.md)를 확인해 주세요.

## ⭐ 스타를 눌러 주세요

도움이 됐다면 오른쪽 위 **⭐ Star**를 눌러 주세요. 더 많은 Gen5W 사용자가 프로젝트를 찾고, 실차 결과 보고가 늘어 지원 차량을 넓히는 데 힘이 됩니다.

[![Star this repo](https://img.shields.io/github/stars/Chunwol/gen5w-kr?style=for-the-badge&logo=github&label=Star&color=f5c518)](https://github.com/Chunwol/gen5w-kr/stargazers)

## 💖 개발 후원

<a href="https://github.com/sponsors/Chunwol"><img src="https://img.shields.io/badge/GitHub%20Sponsors-%E2%99%A5%20%ED%9B%84%EC%9B%90%ED%95%98%EA%B8%B0-ea4aaa?logo=githubsponsors&logoColor=white&style=for-the-badge" alt="GitHub Sponsors에서 후원하기"></a>

- 후원은 자발적인 지원입니다. 특정 기능, 차량별 지원, 설치 대행이나 결과 보증을 구매하는 대금이 아닙니다.
- 후원 여부와 관계없이 누구나 프로젝트를 이용하고 문제를 제보할 수 있습니다.

## 📚 개발 문서

[문서 목록](docs/README.md) · [빌드와 릴리스](docs/ci.md) · [변경 내역](CHANGELOG.md)

## ⚖️ 라이선스

이 프로젝트는 [GPL-3.0-only](LICENSE)로 배포합니다. 오픈소스 고지는 [NOTICE.md](NOTICE.md), 자세한 라이선스 안내는 [라이선스와 소스](docs/licensing.md)를 참고하세요.

설치에는 별도 프로젝트인 [NEMESIS](https://github.com/xwtk/hmg_nemesis)(AGPL-3.0)가 필요합니다.
