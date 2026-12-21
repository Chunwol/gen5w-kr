# 처음부터 설치하기

엔지니어링 모드 진입부터 **Gen5W KR** 설치까지의 안내입니다. NEMESIS Manager가 이미 열리면 **5단계부터** 시작하세요.

비공식 프로젝트이며 제조사의 승인·인증을 받은 제품이 아닙니다. 설치하면 시스템 파일과 설정이 변경됩니다. 설치 실패, 연결 불안정, 표시 오류 또는 복구 작업이 발생할 수 있으며 모든 차량에서의 정상 동작을 보증하지 않습니다. 설치와 설정은 정차 상태에서 진행하세요. HUD는 보조 정보이므로 실제 도로 상황과 교통 표지를 우선하세요. 소프트웨어는 관련 법령이 허용하는 범위에서 무보증으로 제공되며, 법률상 배제할 수 없는 책임을 제한하지 않습니다.

> **무엇을 바꾸나요?** 설치기는 정해진 `/system` 파일(순정 프로젝션 앱의 odex·라이브러리, 무선 기능 선언, `build.prop`의 앱 시작 줄, 부팅 감시기 한 줄을 넣는 `qb_runtime.sh`, 동글을 쓸 때 `bcmdhd.ko`)만 바꾸고 원본을 차 안에 보관했다가 제거 때 되돌립니다. 부트로더·커널·boot/recovery 파티션·zygote 실행 파일·MICOM/CAN은 건드리지 않습니다. 전체 목록은 [README](../README.md#-차에서-무엇을-바꾸나요)에 있습니다. 시스템 파일을 바꾸는 일이므로 [설치 전 복구 준비](pre-install-recovery-checklist.md)를 한 번 읽어 두세요.

## 1. 내 차가 대상인지 확인

차량 화면에서 **설정 → 일반 → SW 정보/업데이트**를 엽니다. 소프트웨어 버전 전체를 개인적으로 기록합니다. NEMESIS 공식 안내의 대상은 버전에 `S5W_M`이 들어가는 Android Gen5W입니다. `S5W_L`, ccNC, 다른 세대에는 이 안내를 적용하지 않습니다.

설치 전에 [지원 차량과 버전](porting.md)을 확인하세요. 같은 V039라도 차종과 원본 파일에 따라 적용 여부가 다릅니다.

준비물은 Windows PC, 데이터 전송용 USB, 데이터 USB 포트가 있는 차량입니다. USB 자료를 먼저 백업하세요. 주차하고 P와 주차 브레이크를 적용한 상태에서 전원을 안정적으로 유지합니다. 하이브리드 READY 상태 작업은 엔진이 켜질 수 있으므로 실외에서 합니다.

## 2. 엔지니어링 모드에 들어가기

한국 코나 Gen5W에서 사용자가 직접 진입한 방법입니다. 설치 USB를 꽂기 전에 메뉴부터 확인하세요.

1. FM 라디오를 켜고 볼륨을 2로 맞춥니다.
2. **설정 → 일반 → SW 정보/업데이트**로 이동합니다.
3. 업데이트 버튼의 **왼쪽 빈 공간 5회 → 오른쪽 빈 공간 1회**를 빠르게 누릅니다. 버튼 자체는 누르지 않습니다.
4. PIN 창에 **`19500625`**를 입력합니다. (차종·연식·펌웨어 버전에 따라 PIN이 다를 수 있습니다. 이 번호로 열리지 않으면 해당 펌웨어용 PIN을 확인해야 합니다.)
5. **Engineering Mode → USB Copy → DSP/Update DSP → Update OTA** 메뉴를 확인합니다.

다른 차량이나 버전에서 화면이 다르면 모델과 소프트웨어 버전을 적어 지원을 요청해 주세요.

## 3. NEMESIS 설치 USB 만들기

1. [NEMESIS 공식 저장소](https://github.com/xwtk/hmg_nemesis)에서 `ota_package.tar`를 받습니다. 우리 앱 설치 ZIP과는 다른 파일입니다. Gen5W KR 설치에는 NEMESIS 1.16.7 이상이 필요합니다. 결과를 공유할 때 NEMESIS 버전을 꼭 적어 주세요.
2. 비어 있는 FAT32 또는 exFAT USB를 준비합니다. 포맷은 기존 자료를 지우므로 백업 후 수행합니다.
3. `ota_package.tar`는 **압축을 풀지 않고 이름 그대로** USB 맨 바깥에 복사합니다. 일반 내비 업데이트 `NaU` 파일과 섞지 않습니다.

```text
USB 드라이브
└─ ota_package.tar
```

공식 저장소의 최신 파일은 바뀔 수 있습니다. 예전 안내의 해시를 다른 버전 파일에 적용하지 말고, 내려받은 커밋과 파일 SHA256을 함께 보관합니다. Windows에서는 파일 우클릭으로 경로를 확인한 뒤 PowerShell의 `Get-FileHash -Algorithm SHA256 -LiteralPath 'E:\ota_package.tar'`로 확인할 수 있습니다. E:는 실제 USB 문자로 바꿉니다.

## 4. 차량에 NEMESIS 설치하고 Manager 열기

1. 차량의 **데이터 전송/내비 업데이트용 USB 포트**에 준비한 USB를 꽂습니다. 충전 전용 포트는 사용할 수 없습니다.
2. 앞서 확인한 **Engineering Mode → USB Copy → DSP/Update DSP → Update OTA**에서 설치를 시작합니다. 이 버튼을 누르면 실제 시스템 변경이 시작됩니다.
3. 진행 표시와 재부팅을 기다립니다. 설치 중 전원을 끄거나 USB를 빼지 않습니다. 미디어의 “지원 파일 없음” 메시지만으로 설치 실패를 판정하지 않습니다.
4. 설치 화면이 끝나고 정상 재부팅되면 USB를 뺍니다. 오류 번호 하나만으로 성공을 판정하지 않습니다.
5. 기본 설정에서는 NAV 버튼을 1.5초 이내 간격으로 세 번 눌러 Manager를 열 수 있습니다. 터치식 공조/버튼 차량 등 물리 NAV 버튼이 없거나 버튼 구성이 다른 차량은 아래 USB 방법을 사용합니다.

USB 방법: 설치 tar를 PC에 보관하고 USB에서 치운 뒤, 메모장으로 아래 내용을 저장합니다. 파일 이름은 **`NEMESIS.data`**이며 `NEMESIS.data.txt`가 아닙니다. Windows 탐색기에서 **보기 → 표시 → 파일 확장명**을 켜서 확인합니다. 메모장 “다른 이름으로 저장”에서 파일 형식을 “모든 파일”로 고릅니다.

```ini
[nemesis]
type=open
id=open-manager
name=Open NEMESIS Manager
version=1
compat=gen5w
```

이 USB를 다시 꽂았을 때 Manager의 **Packages / Services / Logs**가 보이면 다음 단계로 진행합니다. 안 열리면 [NEMESIS 공식 설치 안내](https://github.com/xwtk/hmg_nemesis#quick-installation-guidance)를 확인하세요. Factory Reset이나 다른 펌웨어 쓰기로 대신하지 않습니다.

## 5. NEMESIS 버전 확인

Gen5W KR 설치기는 **NEMESIS 1.16.7 이상**에서만 설치합니다. Manager 화면이나 [NEMESIS 공식 저장소](https://github.com/xwtk/hmg_nemesis)에서 버전을 확인하고, 낮으면 공식 안내대로 먼저 업데이트합니다. 버전을 읽을 수 없을 때의 처리는 [설치 전 복구 준비](pre-install-recovery-checklist.md#버전을-읽을-수-없는-경우)를 보세요.

## 6. Gen5W KR 설치 USB 만들기

1. [최신 릴리스](https://github.com/Chunwol/gen5w-kr/releases/latest)에서 **`gen5w-kr-usb.zip`**을 받습니다. 다른 파일은 받지 않아도 됩니다.
2. (선택) 같은 릴리스의 `RELEASE-SHA256SUMS`와 PowerShell `Get-FileHash -Algorithm SHA256 -LiteralPath '받은 파일 경로'` 값을 비교합니다.
3. 압축을 풀고 **안의 파일 5개**를 USB 맨 바깥에 복사합니다. NEMESIS 설치에 쓴 `ota_package.tar`나 Manager 열기용 `NEMESIS.data`는 치웁니다.

```text
USB 드라이브
├─ NEMESIS.data                 ← 실행 등록 파일
├─ NEMESIS.sh                   ← 설치기
├─ gen5w.kr.portable.zip        ← 설치 패키지 (압축을 풀지 않습니다)
├─ gen5w.kr.portable.zip.md5    ← 패키지 확인값
└─ USB사용안내.txt
```

`USB\gen5w-kr-usb\NEMESIS.data`처럼 폴더가 한 겹 더 들어가면 실행되지 않습니다. `gen5w.kr.portable.zip`은 압축을 풀지 않고 그대로 둡니다.

## 7. Gen5W KR 설치

1. 주차하고 차가 완전히 켜질 때까지 기다립니다(홈 화면이 뜬 뒤).
2. USB를 꽂고 NEMESIS가 실행할지 물으면 **예**를 누릅니다. **예**를 누르기 전에는 아무것도 바꾸지 않습니다.
3. 설치기가 USB의 패키지를 md5로 확인하고, 차에 있는 순정 파일을 검사해 필요한 변경을 그 자리에서 준비합니다. 알아보지 못하는 파일이면 아무것도 바꾸지 않고 멈춥니다.
4. 설치가 끝나면 차가 **한 번 자동 재부팅**합니다. 전원을 끄거나 USB를 빼지 마세요. 5분이 지나도 재부팅이 없으면 실패로 보고 USB를 그대로 회수합니다.
5. PC에서 USB의 **`GEN5W-PORTABLE-REPORT/RESULT.txt`**를 엽니다. `refused`·`failed`는 차를 바꾸지 않았다는 뜻이고, 이유와 다음 행동이 함께 적혀 있습니다.

- `/data` 여유 공간이 모자라면 설치하지 않습니다. 결과에 필요한 용량이 나옵니다.
- 예전 통합본(기본형·동글형)이 설치된 차는 그 설치본의 `remove`로 먼저 순정 복구를 마친 뒤 설치합니다.
- 내장 Wi-Fi가 없는 차는 5GHz를 지원하는 USB Wi-Fi 동글을 꽂아 두면 동글을 씁니다(실제 동글로는 시험하지 않았습니다). 내장 Wi-Fi가 있어도 동글을 쓰려면 USB 맨 바깥에 빈 파일 `GEN5W-FORCE-DONGLE`을 둡니다.

설치 성공은 파일 설치 성공입니다. 폰 연결과 HUD 표시는 아래 8단계에서 따로 확인합니다.

## 8. 휴대폰 사용

- **iPhone (무선 CarPlay):** 블루투스와 Wi-Fi를 켜고 차와 페어링합니다. CarPlay 허용을 물으면 허용합니다. 다음부터는 시동 후 블루투스가 붙으면 무선 CarPlay가 자동으로 시작됩니다. 기준 차량에서 확인했습니다.
- **계기판·HUD 길안내:** CarPlay 지도 앱에서 **실제 길안내를 시작**해야 나옵니다. 네이버 지도·카카오내비·티맵에서 확인했습니다. 지도만 열어 둔 상태에서는 나오지 않습니다. 순정 내비로 안내 중이어도 폰 안내가 시작되면 폰 안내를 우선 보여 줍니다(차 안 앱 **관리 → HUD → 폰 안내 우선**으로 끌 수 있음).
- **HUD 항목 끄기:** 차 안 Gen5W KR 앱의 **관리 → HUD**에서 차선 안내, 단속 카메라, 구간 단속, 어린이 보호구역, 과속방지턱, 터널, 톨게이트, 도착 예정 시각을 하나씩 끌 수 있습니다.
- **Android Auto (무선, 시험 중):** 아직 화면 연결까지 확인하지 못했습니다. 시험하려면 iPhone 블루투스를 끄고, 폰 Android Auto 설정에서 무선 Android Auto를 켠 뒤 차와 연결합니다. 차에 "무선 Android Auto 사용" 창이 뜨면 **사용**을 누르고 1분 기다립니다. 결과와 USB 주행 로그를 이슈로 알려 주시면 도움이 됩니다.
- **유선 CarPlay·Android Auto:** 데이터 케이블로 연결하면 순정 유선 경로를 씁니다.

## 9. 업데이트·제거

**업데이트:** 새 릴리스의 `gen5w-kr-usb.zip` 내용으로 USB 맨 바깥 파일 5개를 모두 바꾸고 7단계를 반복합니다. 설치기가 기존 설치를 알아보고 그 자리에서 바꾼 뒤 한 번 재부팅합니다. 서로 다른 버전의 파일을 섞지 마세요.

**제거:** NEMESIS Manager → **My Packages → Gen5W KR - CarPlay HUD → Uninstall**. 제거 훅이 블루링크 안내 설정과 별(★) 단축키를 되돌리고, 바꾼 시스템 파일을 순정으로 복원한 뒤 재부팅합니다. 제거는 아직 실차에서 확인하지 않았습니다. 제거가 끝난 뒤에 NEMESIS까지 지우려면 NEMESIS 공식 안내의 **Wipe NEMESIS**를 씁니다.

**자동 적용 끄기(비상):** USB 맨 바깥에 확장자 없는 텍스트 파일 `GEN5W-PORTABLE-RESCUE`를 만들어 첫 줄에 `disable-portable-v1`이라고 적고 꽂습니다. 화면 확인 없이 다음 부팅부터 자동 적용을 끄고 원래 상태로 돌립니다. 실차에서 확인하지 않은 비상 경로입니다. Windows가 `.txt`를 숨겨 붙이지 않았는지 확인하세요.

## 10. 막혔을 때

| 증상 | 먼저 확인 |
|---|---|
| Engineering Mode 진입/PIN 실패 | 정확한 모델·버전·자리 수. 알려지지 않은 코드 반복 입력 금지 |
| USB를 꽂아도 실행 확인이 안 뜸 | USB 맨 바깥에 `NEMESIS.data`가 있는지, `.txt` 이중 확장자, 데이터 포트, 차가 완전히 켜졌는지 |
| `refused` (NEMESIS 버전) | NEMESIS 1.16.7 이상으로 공식 업데이트 |
| `refused` (여유 공간) | 결과의 필요 용량 확인. 지도 업데이트 잔여물 등 정리 |
| `refused` (기존 설치) | 예전 통합본을 먼저 제거(`remove`)하고 다시 꽂기 |
| 재부팅 뒤 무선 CarPlay가 안 붙음 | 폰 블루투스·Wi-Fi 켜짐, CarPlay 허용 여부. 시동을 한 번 껐다 켜서 다시 확인 |
| HUD가 없음 | CarPlay 연결 중인지, 지도 앱에서 실제 안내 중인지, 관리 → HUD 설정 |

설치하거나 시험했다면 잘 됐든 안 됐든 [설치 결과 공유](https://github.com/Chunwol/gen5w-kr/issues/new?template=result.yml)로 알려 주세요. `GEN5W-PORTABLE-REPORT` 폴더의 `RESULT.txt`·`LOG.txt`를 첨부하고, 주행 로그(`GEN5W-DRIVELOG`)는 개인정보를 확인한 뒤 필요한 부분만 올립니다. VIN·전화번호·MAC·SSID/비밀번호·제조사 파일은 올리지 않습니다.

설치 기준: [NEMESIS 공식 안내](https://github.com/xwtk/hmg_nemesis), [Manager 사용법](https://github.com/xwtk/hmg_nemesis/blob/main/02-Debugging-Execution-Interface.md). 엔지니어링 모드 진입 순서는 한국 코나 사용자의 확인을 반영했습니다.
