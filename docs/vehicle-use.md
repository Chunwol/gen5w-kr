# Gen5W KR 사용 안내 (범용판)

처음 설치한다면 [설치 가이드](beginner-guide.md)를 먼저 읽으세요. 이 문서는 설치 뒤의 사용·업데이트·제거·로그를 정리합니다.

비공식 프로젝트로 설치 시 시스템 파일과 설정이 바뀝니다. 설치 실패·연결 불안정·표시 오류·복구 작업이 생길 수 있으며 정상 동작을 보증하지 않습니다. 설정은 정차 상태에서 하고, HUD보다 실제 도로 상황과 교통 표지를 우선하세요.

## 설치와 업데이트

1. [최신 릴리스](https://github.com/Chunwol/gen5w-kr/releases/latest)의 `gen5w-kr-usb.zip`을 풀어 안의 파일 5개(`NEMESIS.data`, `NEMESIS.sh`, `gen5w.kr.portable.zip`, `gen5w.kr.portable.zip.md5`, `USB사용안내.txt`)를 USB 맨 바깥에 복사합니다.
2. 차가 완전히 켜진 뒤 USB를 꽂고 NEMESIS 실행 확인에서 **예**를 누릅니다.
3. 설치·업데이트가 끝나면 한 번 자동 재부팅합니다. 결과는 USB의 `GEN5W-PORTABLE-REPORT/RESULT.txt`와 `LOG.txt`에 남고, USB 쓰기가 실패할 때를 대비해 차 안(`/data/local/tmp/gen5w-usb-report`)에도 남습니다.

업데이트도 같은 순서입니다. 설치기가 기존 설치를 알아보고 그 자리에서 바꿉니다. 오류가 나면 같은 작업을 반복하기 전에 `GEN5W-PORTABLE-REPORT` 폴더를 PC에 보관하세요.

USB 맨 바깥에 둘 수 있는 파일:

| 파일 | 뜻 |
|---|---|
| `GEN5W-FORCE-DONGLE` (빈 파일) | 내장 Wi-Fi가 있어도 USB Wi-Fi 동글을 씀 |
| `GEN5W-IGNORE-SPACE` (빈 파일) | `/data` 여유 공간 부족 경고를 무시하고 설치 시도 (권장하지 않음) |
| `GEN5W-LOG-OFF` (빈 파일) | 이 USB에는 주행 로그를 쓰지 않음 |
| `GEN5W-PORTABLE-RESCUE` (내용 `disable-portable-v1`) | 비상용. 자동 적용을 끄고 원래 상태로 되돌림 (실차 미확인) |

## 사용

- **무선 CarPlay:** iPhone을 차와 블루투스로 연결하면 무선 CarPlay가 시작됩니다. 연결 순서와 시간 제한은 [무선 연결 로직](wireless-connection-logic.md)에 있습니다.
- **계기판·HUD:** CarPlay 지도 앱에서 길안내를 시작하면 표시됩니다. 네이버 지도·카카오내비·티맵에서 실차 확인했습니다.
- **차 안 앱:** 홈 화면의 Gen5W KR 앱(또는 NEMESIS Manager의 My Packages → Gen5W KR - CarPlay HUD)에서 상태를 보고, **관리 → HUD**에서 항목별 표시와 폰 안내 우선을 바꿀 수 있습니다. 자세한 화면은 [차 안 화면](in-car-ui.md)을 보세요.
- **무선 Android Auto:** 시험 중입니다. 시험 순서는 USB의 `USB사용안내.txt` 맨 위에 있습니다.

## 주행 로그

USB를 꽂아 두면 USB 맨 바깥 `GEN5W-DRIVELOG/` 폴더에 연결·HUD 기록을 남깁니다. 차 내부 저장소에는 쓰지 않습니다. 화면 협상·무선 연결 줄은 `pin-00.log`·`pin-01.log`에 따로 오래 보관합니다. 기록에는 길 이름처럼 위치를 짐작할 수 있는 내용이 들어갈 수 있으니 공개 이슈에 올리기 전에 확인하세요. 형식은 [주행 진단 기록](drive-log.md)을 보세요.

## 제거

NEMESIS Manager → **My Packages → Gen5W KR - CarPlay HUD → Uninstall**. 제거 훅이 블루링크 안내 설정, 별(★) 단축키, 네트워크 ADB 값을 되돌리고 시스템 변경을 순정으로 복원한 뒤 재부팅합니다. 실차에서는 아직 확인하지 않았습니다. 제거 뒤에도 차 안 `/data/local/gen5w-portable`에 복구 기록이 남을 수 있습니다.

## 핫스팟과 무선 연결

일반 핫스팟과 CarPlay·Android Auto는 Wi-Fi 장치 하나를 함께 씁니다. 폰 프로젝션이 연결되면 일반 핫스팟이 꺼질 수 있습니다. 무선 연결용 Wi-Fi 이름·비밀번호는 순정 설정을 그대로 쓰며 앱이 바꾸지 않습니다.
