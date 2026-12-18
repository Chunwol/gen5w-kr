# 변경 내역

## 미출시 (개발 중)

## 0.3.167

- 순정 내비 안내 중 CarPlay·AA를 연결하면 HUD에 폰 안내가 나오지 않던 문제: 12/15 08:20 로그에서 순정 내비에 목적지가 있는 상태(`HUD owner=STOCK`)로 08:22:03 CarPlay가 연결되고 08:22:06 경로 안내 구독(`route.start accepted=true`)까지 됐지만, 소유자는 계속 STOCK이었고 순정은 화면 뒤에서 자기 경로로 `updateTBTInfo`(active)·남은 거리·SubInfo·Trap을 분당 수십 번 계속 보냈습니다. 우리 앱은 순정 목적지(`State_Destination`)가 있으면 HUD를 순정에 넘기도록 되어 있어 폰 안내를 보내지 않았습니다.
  - 이제 폰 안내가 실제로 진행 중일 때(CarPlay는 해석된 경로 안내가 있을 때, AA는 최근 2분 안에 회전 안내를 받았을 때) 순정 상태가 ACTIVE·UNKNOWN이어도 폰이 HUD를 가집니다(`HUD phone-first=1`). 순정 내비 후크에는 `PHONE_GUIDING` 방송에 `priority=true`를 실어 보내고, 후크는 이 임대(15초, 2초마다 갱신)가 유효한 동안 순정 경로의 회전 안내·SubInfo·남은 거리·차선·PE_00(주차·공조 제외)을 막고 Trap은 폰 막대와 지도 경고로 바꿉니다. 순정이 ACTIVE여도 CarPlay 경로 구독을 미루지 않습니다.
  - 폰 안내가 끝나면(경로 종료·AA 종료·임대 만료) 임대를 풀어 순정 경로가 그대로 다시 나옵니다. 순정 경로는 지우거나 바꾸지 않습니다.
  - 관리 화면 HUD 표시 항목에 "폰 안내 우선"(`phone_first`, 기본 켬)을 추가했습니다. 끄면 예전처럼 순정 목적지가 있으면 순정이 HUD를 가집니다.
  - 실차 미확인: 순정이 다시 그리는 주기 사이에 화면이 잠깐 바뀌는지, AA에서도 같은 상황이 생기는지는 차 로그로 확인해야 합니다.

## 0.3.166

- HUD 표시 항목·경고 거리 설정: 차 화면 관리 탭의 HUD 아래에 "HUD 표시 항목"과 "HUD 경고 시작 거리"를 추가했습니다. 값은 앱 데이터 폴더의 `hud-options`(키=값 줄)에 저장하고, 바꾸면 `ACTION_HUD_PREFS_CHANGED`로 서비스가 다시 읽어 지금 HUD에 있는 내용을 바로 다시 보냅니다. 파일이 없거나 값이 이상하면 지금까지와 같은 기본값을 씁니다.
  - 항목(기본 모두 켬): 차선 안내(끄면 차선 프레임을 비움), 과속 단속 카메라(끄면 카메라 프레임을 보내지 않지만 구간 단속 판단용 추적은 계속), 구간 단속, 어린이 보호구역, 과속방지턱, 터널(PE_00), 지도 톨게이트 미리 안내(0xb2 선표시), 도착 예정 시각(`updateTBTSubInfo` 시각 칸을 비움).
  - 거리: 단속 카메라 0(순정 표: 제한 속도별 210~830 m, 기타 카메라 100 m)·200·300·500·700·1000 m(값을 고르면 모든 카메라에 같은 거리), 어린이 보호구역 100·150(기본)·200·300·500 m, 과속방지턱 50·100(기본)·150·200·300 m, 터널 300·500·1000(기본) m(PE_00 거리 한계 1023 m), 지도 톨게이트 300·500·1000(기본) m.
  - 폰 내비가 안내할 때 우리 앱이 보내는 것만 바뀝니다. 순정 내비 안내는 그대로입니다. 로그 `HUD_PREFS: … lanes=… camera_m=…`.
  - 순정 내비 HUD 설정 메뉴의 항목 이름·구성은 순정 코드에서 확인하지 않았습니다. 여기 항목은 이 앱이 실제로 보내는 것 기준입니다.

## 0.3.165

- 무선 Android Auto 처음 연결이 순정 확인 창에서 멈추던 문제: 순정 PhoneProjection 분석(로컬 비공개 분석 aa-firstconnect-20261218)에서, 처음 연결하는 폰은 무선 등록(GPM의 `requestDeviceInfoAdd`) 뒤 "블루투스에서 시작한 연결" 주소(`START_SPP_CONNECT_FOR_CONNECTIVITY`)가 있어야 확인 창까지 가고, 확인 창에서 '예'를 누르면 순정은 `init_popup=1`을 저장하고 SPP를 끊은 뒤 CarPlay로 표시된 주소만 다시 연결합니다(AA 폰은 그대로 멈춤). 0.3.164의 SPP 재요청은 그 주소를 먼저 보내므로 확인 창까지는 갑니다. 이제 확인 창의 답(`com.android.app.PhoneProjection.AA_FIRST_CONNECTED`, `initPopupDone=true`)이 우리 후보 폰이고 우리 AA용 AP가 켜져 있으면 4초 뒤 순정 장치 목록의 "연결" 동작(`SEND_CONNECTION_PHONEPROJECTION`, `deviceAddress`)을 한 번 보냅니다. 순정은 이때 `on_off=1`로 두고 SPP를 `auto_connection=1`로 다시 연결하거나 바로 `connectPP`를 부릅니다. 이 방송을 우리가 받지 못하는 경우를 위해, AP가 켜진 뒤 15초부터 10초 간격(최대 12번)으로 순정 등록이 AA이고 확인 창을 이미 수락했는데(`getWLDInitPopup`) 순정이 연결 중도 연결됨도 아니면 같은 동작을 한 번 보냅니다. AP 한 번에 한 번만 보냅니다. 로그 `path=relay event=aa-first-connected`, `event=aa-connect why=first-connected|stalled`.
- 무선 Android Auto 연결 해제: 순정 GPM 분석(aa-teardown-20261218)에서 AA 소켓(차가 40515번 포트로 받음)에는 keep-alive가 없고, 무선 핑 시간 초과(3초)는 `setHUDisconnectAA`만 표시해 폰이 사라졌을 때 세션이 바로 끝나는지 확인할 수 없었습니다. CarPlay와 같은 방식으로, 순정 AA 연결(40515번)의 상대 주소로 그 폰의 MAC을 찾고 핫스팟 접속 목록에서 그 MAC이 3초 넘게 빠지면 순정이 설정 화면에서 쓰는 `PPManager.disconnectPP(2, 주소, 일련번호, 1)`로 AA를 끝냅니다. 순정이 AA를 연결됨으로 보고할 때만 동작하고, 자동 재연결 설정(`auto_connection`)은 건드리지 않아 폰이 돌아오면 다시 연결됩니다. 폰을 알아보려고 AA 중에는 5초마다 연결 표를 읽습니다. 폰 블루투스가 끊겨 우리 AA용 AP를 끌 때도 순정 AA가 연결돼 있으면 먼저 같은 방법으로 끝냅니다. 다른 기기는 영향을 주지 않습니다. 로그 `path=relay event=aa-stations`, `event=aa-phone`, `event=aa-phone-left`, `event=aa-end`.
- 폰 판별 코드(`ApPresence`)를 DiPO와 무선 호스트가 함께 쓰도록 `shared/src/kr/gen5w/net`으로 옮기고 포트를 인자로 받게 했습니다(CarPlay 7000, AA 40515).
- 실차 미확인: 순정이 확인 창 답 방송을 우리에게 보내는지, `disconnectPP`가 이 차에서 무선 AA를 끝내는지는 차 로그로 확인해야 합니다.

## 0.3.164

- 별(★) 버튼으로 앱이 열리지 않던 문제 수정: 휴대용 빌드는 코어가 부팅 때 스스로 켜지지 않도록 `StartReceiver`를 꺼 둡니다(`android:enabled=false`). 그런데 별 버튼 동작(`kr.gen5w.action.STAR_SHORTCUT`)도 같은 수신기에 있어서, 순정이 별 버튼 신호를 보내도 받을 곳이 없었습니다. 12/17 18:07:42 로그: 순정 ModeManagerService가 별 버튼 신호를 보냈지만(`Unable to start service Intent { act=kr.gen5w.action.STAR_SHORTCUT }`, 같은 신호의 서비스 시도) 우리 화면 START가 없었습니다. 별 버튼만 받는 `StarReceiver`를 따로 두고 늘 켜 둡니다. 화면만 열고 코어는 켜지 않습니다. CarPlay·AA 화면에서도 순정은 같은 신호를 보냅니다. 로그 `STAR_KEY: pressed -> open`.
- 지도 구역 경계 교차로: 진출 도로가 옆 지도 구역(parcel)에 있는 안내 레코드(B 항목 bit 28 + 방향 3비트)를 이제 읽습니다. 방향 번호는 순정 `CMainMapDalMgr::GetNeighborParcelId`(0x03262dfc) 디스어셈블로 0 북, 1 북동, 2 동, 3 남동, 4 남, 5 남서, 6 서, 7 북서임을 확인했고, 실제 지도(서울 두 곳) 경계 교차로 184곳에서 모두 순정 안내 코드를 얻었습니다.
- 무선 CarPlay 중 iPhone의 Wi-Fi·블루투스를 끄면 차에 CarPlay가 남아 열리지 않던 문제: 12/17 로그에서 18:42:54 블루투스가 끊긴 뒤에도 순정 세션은 18:44:21까지 끝나지 않았고, 그 사이 CarPlay 화면을 연 두 번(18:43:54, 18:44:00) 모두 순정이 화면을 바로 닫았습니다. 우리 중계는 블루투스가 끊겨도 Wi-Fi 세션을 유지하도록 되어 있어(정상 동작) 폰이 실제로 떠났는지는 핫스팟 접속 목록으로 판단합니다. 대수가 아니라 CarPlay를 쓰는 그 폰을 봅니다. 순정 TccCarPlay가 7000번 포트로 받은 연결(12/17 로그 `Accepted connection from 192.168.0.162:52991 to 192.168.0.1:7000`, 12/15·12/16은 IPv6 링크 로컬)의 상대 주소를 `/proc/net/tcp`·`tcp6`에서 읽고, 순정 DHCP 임대·`/proc/net/arp`·`ip neigh`로 MAC을 찾습니다. 순정 WifiStateMachine이 권한 없이 보내는 `WIFI_AP_STATION_CONNECTED_CHANGED_ACTION`의 접속 목록(`connected devices`, MAC·IP)에서 그 MAC이 3초 넘게 빠지고 USB 연결이 없을 때만 순정 `CarPlayService.disconnectCarPlay()`로 세션을 닫습니다. 다른 폰이나 AA 기기가 핫스팟에 남아 있어도, 반대로 다른 기기가 빠져도 판단에 영향을 주지 않습니다. 폰을 특정하지 못하면 이전 목록에 기기가 하나뿐이었을 때 그 기기로 보고, 그것도 안 되면 핫스팟이 비었을 때만 닫습니다. 이 방송과 7000번 연결 읽기가 실차에서 되는지는 아직 확인하지 못했습니다. 안 되면 아무 동작도 하지 않습니다. 로그 `path=dipo event=ap-stations`, `event=ap-phone`(phone/source), `event=phone-left-ap`.
- 무선 Android Auto가 블루투스 연결 뒤 Wi-Fi를 켜지 않던 문제: 12/17 20:28·20:36 로그에서 순정 PhoneProjection에 이 폰의 무선 등록 정보가 없어(`getPPWLDInfo(), Not Exist device info`) 우리 판정이 `not-carplay profile=0 apple=false`로 끝났고, AA용 AP는 순정 프로필이 Android Auto일 때만 켜도록 되어 있어 Wi-Fi가 꺼진 채였습니다. 20:36:43 순정 SPP 연결 요청(`requestConnectSPP`, `btcmSppConnect`)도 AP가 꺼진 상태에서 나가 그 뒤로 진행이 없었습니다. 이제 순정 프로필이 없어도 폰의 블루투스 서비스 목록에 Android Auto 무선 서비스(UUID `4de17a00-52cb-11e6-bdf4-0800200c9a66`, 순정 HKMC_GPM이 연결하는 것)가 있고 Apple 기기가 아니면 AA용 AP(모드 2, 순정 연결용 SSID/PSK)를 켜고, AP가 준비되면 1.5초 뒤 순정 SPP 연결을 한 번 더 요청합니다. 순정 무선 등록 정보가 없는 상태에서 GPM이 끝까지 진행하는지는 실차에서 확인해야 합니다. 로그 `path=stock event=sdp result=aa-wireless`, `path=relay event=aa-ap`, `event=aa-spp`.
- 회색 갈림길 직진 아이콘(0x90~0x95): 순정은 이 코드를 HAF v3 지도 변환에서만 만듭니다. 차의 HAF v4 변환(ConvertingRGCode)은 해당 방향을 일반 방향으로 바꾸고, 실제 지도 22개 구역 86,284개 레코드에도 그 방향이 없습니다. 이 차의 순정도 보내지 않으므로 그대로 둡니다.

## 0.3.163

- 순정 지도 안내 코드로 계기판 아이콘 결정: 차의 순정 지도(HAF v4)에는 교차로마다 (들어오는 링크 → 나가는 링크) 단위로 순정 안내 코드(uHafRgCode)가 들어 있습니다. 폰이 안내하는 교차로를 지도에서 확정하면, 그 출구의 지도 코드를 순정 엔진과 같은 변환(ConvertingRGCode → GetTurnIconIdByCode → RGIconIDToClusterDispType, 65536개 코드 전부를 순정 함수로 실행해 만든 표)으로 계기판 코드로 바꿔 보냅니다. 근접 프레임에는 지도 곁가지·방향을 함께 씁니다. 목적지·경유지·배 아이콘은 그대로 두고, 지도 코드가 폰 방향과 좌우가 반대면 쓰지 않습니다. 지도에 코드가 없거나(직진 등) 매칭이 안 되면 지금처럼 폰 정보를 씁니다. 로그 `MAPGUIDE[CP|AA]: apply|conflict rg=… map=… phone=…`, MAPMATCH 진단의 `rg=`.
- 지도 톨게이트 표시: 폰 경로를 따라 1 km 안에 지도 안내 코드가 요금소(0xb2)인 지점이 폰의 다음 안내 지점보다 먼저 있으면, 순정처럼 그 지점을 먼저 안내합니다(아이콘 0xb2, 거리 = 톨게이트까지, 다음 아이콘 = 폰 안내). 로그 `TOLL_POS: dist=…m` / `clear`.
- 졸음쉼터 코드 수정: 0xb7(휴게소) → 0xb6. 순정 그림 묶음에서 RG 0x62 그림이 "졸음쉼터"이고 계기판 코드는 0xb6입니다.
- 근거: 순정 그림 묶음(oem_std5_hyundai.npkg) 이름 해시(djb2) 역추적으로 RG id ↔ 그림 ↔ 계기판 코드를 맞췄고, 실제 지도에서 강남 교차로 우회전 0x3420→0x43, 좌회전 0x2420→0x46, 톨게이트 0x0046→0xb2, 터널 입구 0x4920=통과(아이콘 없음)를 확인했습니다. 실차 미확인.

## 0.3.162

- 위치 기반 터널 표시 유지 보강: 0.3.161은 터널 입구에서 100 m 넘게 떨어진 곳에서 GPS가 끊기면 10초만 유지해, 터널 안에서 표시가 꺼질 수 있었습니다. 이제는 GPS가 끊기면 마지막 속도로 남은 거리를 줄여 가며(입구 이후 0) 최대 10분 유지합니다. 위치가 다시 잡히면 즉시 지도로 다시 판단합니다(로그 `TUNNEL_POS: … via=hold`).

## 0.3.161

- 위치 기반 터널 표시: 지금까지 HUD 터널 표시(PE_00)는 폰이 안내하는 회전 지점의 출구가 지도에서 터널일 때만 켜졌습니다. 그래서 회전 없이 직진하다 들어가는 터널(12/17 08:17~08:20 구간)에서는 켜지지 않았습니다. 이제 차 위치를 HAF 지도 도로에 맞춘 뒤, 폰 경로를 따라 1 km 안에 터널 구간이 시작되면 그 거리로 표시를 켭니다. 터널 안에서는 거리 0을 보내고, 터널 안에서 GPS가 끊겨도 최대 10분까지 유지합니다. 정지 중에는 상태를 그대로 유지합니다. 갈림길에서는 폰이 확정한 회전 방향이나 분명한 직진 길만 따라가고, 애매하면 표시하지 않습니다(카메라 경고와 같은 규칙). 회전 지점 기준 터널과 함께 쓰며, 둘 중 가까운 거리를 보냅니다. 로그: `TUNNEL_POS: dist=…m via=route|road` / `clear why=…`.
- 터널 회전 아이콘은 여전히 없습니다. 순정에서 확인된 터널 글리프가 없습니다(0xb0은 배).

## 0.3.160

- CarPlay 화면 멈춤 자동 복구: 12/17 08:37:15 순정 네이티브가 `CarPlaySessionScreenTimeout`을 낸 뒤 순정 DipoService는 표시만 하고 복구하지 않아, 운전자가 다른 화면에 갔다 올 때(08:38:28)까지 화면이 멈춰 있었습니다. 그때 순정이 한 요청(untakeScreen, requestUI("nowplaying:"), requestUI(""))을 이제 CarPlay 화면이 앞에 있을 때 자동으로 보냅니다: 1.5초 뒤 requestUI(""), 이후 4초 간격으로 최대 2번 순정 복귀 순서. 화면이 다시 시작되면(onScreenStarted) 멈춥니다. 로그: `Gen5wDisplay screen.timeout / screen.recover / screen.recovered`.
- 원인: 시간 초과는 남은 로그 전체에서 12/13 08:34:58과 12/17 08:37:15 두 번입니다. 12/17은 알림 소리(audioType 5) 뒤였지만 12/13에는 알림 소리가 없었고, 12/13 12:26·12/17 08:40의 알림 소리 때는 멈추지 않았습니다. 알림만으로는 설명되지 않으며, 영상 프레임 기록이 없어 원인은 미확정입니다.

## 0.3.159

- 별(★) 버튼: 0.3.158에서도 12/17 08:38:54 별을 누르자 순정 버튼 설정 화면(`com.android.buttonsettings/.ButtonSettings`)이 떴고, 상태는 `sw_star_key=off`, UI 기록에 별 저장 줄이 없었습니다. 사용자가 설치 뒤 다시 켜야만 적용되는 구조였습니다. 이제 앱(CoreService)이 시동 때와 20초·90초 뒤에 켜짐 표식(`/data/nemesis/gen5wkr.star-key`)이 있는데 값이 순정 기본값(`CUSTOM_SHORTCUT`)이면 `IModeManager.setCustomKey`(binder 37)를 직접 불러 다시 묶습니다. 운전자가 순정 설정에서 다른 기능을 고른 경우는 건드리지 않습니다. 결과는 `STAR_KEY:` 로그로 남고, 진단 상태에 `star_marker`와 `star_prop`가 추가됩니다.
- HUD 고가차도 아이콘: 12/17 08:17~08:20 폰이 보낸 직진 안내의 도로명이 "오류고가차도"였는데, 이름에 '고가'가 있다는 이유로 고가차도 진입 아이콘(0x58)을 59번 보냈습니다. 이제 "진입"이나 "옆"이 있는 안내 문구(차 로그 예: "왼쪽 지하차도 진입")일 때만 고가·지하차도 아이콘을 쓰고, 도로명만 있거나 "방면"이 들어 있으면 원래 화살표를 그대로 보냅니다.

## 0.3.158

- 별(★) 버튼 단축 실행: 켜도 별 버튼을 누르면 순정 배정 화면이 떴습니다. 순정 `ModeManagerService`는 부팅(systemReady)과 사용자 프로필 전환 때 `restoreCustomKeyCode()`로 `/oem_data/mode/<사용자>_persist.sys.key.custom` 백업 값을 다시 적용합니다. 우리는 `setprop`만 바꿔서 다음 시동 때 순정 기본값(`CUSTOM_SHORTCUT`, 배정 화면)으로 되돌아갔습니다. 이제 순정 설정 앱과 같은 `IModeManager.setCustomKey`(트랜잭션 37)를 `service call`로 불러 백업 파일까지 함께 씁니다. 실패하면 이전처럼 setprop으로 적용하고 UI 기록에 남깁니다. 끄기와 패키지 삭제 때의 복원도 같은 경로를 씁니다.
- 3km 원거리 회전 설정: 차 로그(12/14, 12/16)에서 3km가 넘는 안내 93프레임은 모두 실제 회전 아이콘(0x47·0x46·0x43)으로 나갔고, 직진(0x41)은 없었습니다. 설정은 꺼진 대로 동작하고 있습니다. 원인을 확인할 수 있도록 설정이 바뀔 때마다 `HUD_PREFS:` 줄을 주행 로그에 남깁니다.

## 0.3.157

- HUD 파란 단속 표지: 지도 TP type 1/sub 1 카메라를 speedInfoType 3·경고 2로 보내고 있었습니다(정적 분석 경로). 차 로그에서 이 종류 카메라 3곳 근처의 순정 프레임 52개는 모두 1/1이었고, 모든 차 로그 1,080개 순정 프레임에 speedInfoType 3은 없습니다. 12/16 18:34 이 카메라(id 71275)에 다가갈 때 파란 표지가 보이다가, 뒤 카메라(type 20, 1/1)로 바뀌며 빨간색이 됐습니다(사용자 관찰과 시각 일치). 이제 1/1로 보냅니다.
- HUD 회전 직후 화살표 튐: CarPlay는 다음 안내를 먼저 고르고 거리는 0.7~4초 뒤에 보냅니다. 그 사이 폰의 기본 화살표(거리 0)가 나갔다가, 거리가 오면 지도 모양 화살표로 바뀌어 다른 화살표가 1~4초 비쳤습니다(12/14~16 회전 갱신 1,315번 중 9번). 이제 거리가 있던 안내는 새 안내의 거리가 올 때까지 최대 5초 그대로 둡니다. 차선과 남은 거리·시간은 계속 갱신합니다.

## 0.3.156

- 0.3.155가 차에서 공간 부족(255MB < 300MB)으로 설치를 멈췄습니다. retired 정리가 동작하지 않았는데, 차의 toolbox `ls`에 `-t`가 없어 목록이 비었기 때문입니다. 이제 셸의 `-nt` 비교로 가장 최근 것을 고릅니다. 시험은 `-t`를 거부하는 ls로 돌립니다.
- 같은 보고서에서 차의 DeviceStorageMonitor 값을 처음 확인했습니다. df가 232MB를 비었다고 보여 줄 때 안드로이드가 쓸 수 있는 공간은 114MB였고, 설치 하한은 99.19MB(기본 10%)였습니다. 안드로이드가 쓰지 못하는 블록을 df가 여유 공간에 넣어 계산하기 때문입니다. pm 거부의 원인이 공간이라는 근거가 이것으로 강해졌습니다.

## 0.3.155

- 0.3.153 설치가 차에서 실패했습니다(12/16 17:57, /data 여유 231MB, 사전검사 기준 163MB 통과, pm이 wireless-host.apk와 gen5w-core.apk를 거부). 실패 원인을 남기려던 logcat 저장이 차에 없는 `tail` 때문에 비어 있었습니다. 이제 logcat 전체를 저장하고 이유 줄은 셸 안에서 고릅니다. 시험은 tail/head를 없앤 상태로 돌립니다.
- 같은 보고서에서 `/data/local/gen5w-portable/retired`가 991MB 중 565MB를 차지했습니다. 설치마다 약 13MB씩 쌓였고 아무 스크립트도 읽지 않습니다. 이제 설치할 때마다 가장 최근 1개만 남기고 지웁니다.
- 차의 설치 기록을 보면 pm은 여유 공간이 230~272MB일 때 거부했고 258MB 이상일 때 받았습니다(272MB는 1번 성공, 2번 실패). 안드로이드 기본값 10%(99MB)보다 높은 기준을 쓰는 것으로 보여 필요 공간을 최소 300MB로 올렸습니다. 실제 기준을 확인하려고 `settings`의 저장공간 기준값과 `dumpsys devicestoragemonitor`를 space.txt에 남깁니다.

## 0.3.154

- HUD 구간단속: 과속 표시(overSpeedAlarm)도 보냅니다. 순정 규칙 중 두 검사를 모두 하는 쪽을 따릅니다. 지금 속도가 제한보다 높거나, 시작 50m 뒤부터 구간 평균(지난 거리/걸린 시간, 정차 시간 포함)이 제한보다 높으면 1입니다. 지금까지 본 이 차 HUD는 이 값과 관계없이 같은 빨간 제한 표지만 그렸습니다. 다른 계기판은 이 값을 쓸 수 있어 넣어 둡니다. 평균은 10초마다 `SECTION: avg=` 로그에 남습니다.
- 단속 카메라의 과속 표시는 전과 같습니다(지금 속도 > 제한).

## 0.3.153

- HUD 단속 카메라: 폰이 다음 회전을 알린 지점보다 60m 이상 앞에 있는 교차로는, 지도에서 직진 방향이 하나로 분명할 때(25° 안에 한 갈래, 25~45°에 다른 갈래 없음, 로터리 아님) 그대로 지나가며 카메라를 찾습니다. 지금까지는 확인되지 않은 갈림길에서 탐색을 멈춰, 그 뒤의 카메라를 늦게 보여 줬습니다.
- HUD 구간단속: 경로 위에서 구간 시작 카메라를 지나면 구간 끝 카메라를 지날 때까지 제한속도 숫자만 계속 띄웁니다. 과속·평균속도 판단은 하지 않습니다(경고는 CarPlay가 담당). 다른 도로로 5회 연속 바뀌거나 30km를 넘으면 끝냅니다. 그 사이 단속 카메라가 나오면 카메라가 먼저입니다.
- HUD 어린이보호구역·과속방지턱: 폰 안내 중 경로 앞의 지도 기록(NT 1/4/0, HM 1/10/0)을 읽어 순정과 같은 값(warningZone 2·csa 53, warningZone 8·csa 59)으로 보냅니다. 시작은 어린이보호구역 약 150m, 과속방지턱 약 100m 전입니다(순정 차량 기록에서 추정). 카메라·구간단속이 우선입니다. 급커브·합류 경고는 순정 엔진에 HUD로 보내는 코드가 없어 만들지 않았습니다.

## 0.3.152

- USB 업데이트가 APK 설치 단계에서 실패하던 원인으로 /data 공간을 지목했습니다(추정). 12/13~16 설치 기록에서 여유 공간이 설치마다 493MB에서 230MB로 줄었고, 실패는 249·272·230MB에서만 났습니다. Android 4.4 pm은 /data의 10%(최대 500MB)를 남기지 못하면 APK를 거부합니다. pm이 출력한 실패 이유는 아직 기록된 적이 없습니다.
- 설치 전에 그 하한과 설치 중 필요한 공간(약 64MB)을 함께 계산합니다. 부족하면 이전 실패에서 남은 패키지 사본, 이 패키지의 NEMESIS 임시 폴더, 오래된 retired 상태(최신 1개 유지)를 먼저 정리합니다. 그래도 부족하면 아무것도 바꾸지 않고 숫자와 함께 거부합니다.
- 업데이트 때 만들던 24MB 복원용 패키지 사본을 없앴습니다. 대신 NEMESIS가 기존 패키지와 등록을 지운 뒤 실패하면, 같은 실행 안에서 새 설치로 한 번 더 시도합니다. package-pre는 이 부팅의 재시도 표식이 있을 때만 그 인계를 이어받습니다.
- 실패하면 전체 logcat(main+system 3000줄), pm 경로, /data 사용량을 `nemesis-logcat.txt`와 `space.txt`에 남기고, 실패 이유 줄을 LOG.txt에 옮깁니다.
- HUD: 폰이 "왼쪽 유지"를 보냈는데, 지도에서는 직진 본선에 오른쪽 갈래만 있는 지점(12/11 장곡지하차도, 12/13 신길지하차도)에서 Y자 대신 지도 교차로 모양(직진 화살표와 오른쪽 갈래)을 그립니다. 두 갈래가 같은 방향 칸으로 겹치는 경우(12/10 09:52)에는 폰의 Y자를 유지합니다.
- 차량 지도 ADAS 레이어(VIT_KOR_ADAS.hafaip)에서 지금 달리는 도로·방향의 제한속도를 읽는 리더를 추가했습니다. 링크 형상과 차량 위치·진행 방향을 맞춰 읽고, 15m 안의 다른 도로와 값이 다르면 비웁니다. 서울 구간 22,399개 지점 자체 검사에서 95.2% 일치, 3.0% 모호(공란), 불일치 0건이었습니다.
- 다만 HUD로는 보내지 않고 주행 로그(`ROAD_LIMIT`)에만 남깁니다. 한국 순정 엔진은 일반 도로 제한속도를 HUD 경고 프레임으로 보내지 않습니다(구간단속 종점 값만 사용). 차에서 보인 `유형 1·60/70/80` 프레임은 고정 카메라였습니다. 같은 형식으로 보내면 HUD가 카메라로 그리므로, 순정의 표시 경로가 확인될 때까지 출력은 꺼 둡니다.

## 0.3.151

- 패널을 연 채 CarPlay를 시작하면 영상 스트림은 1920인데 순정 화면 속성이 1280px·163mm로 남아, 아이폰이 아이콘 줄(Dock)을 아래로 배치하고 터치 HID 범위가 1280으로 잡히던 문제를 고쳤습니다(실차 2026-12-16 `screenProperties 1280x720 163x92`). 관리 세션 생성 때만 1920px와 순정 전체 패널 폭(`mY()`, 243mm)을 넘기고, 순정 배치 판단용 `ay`는 생성 직후 1280으로 되돌립니다.
- 0.3.131에 같은 보정이 있었으나 0.3.134에서 근거 없이 제거됐습니다. 당시 화면 멈춤(`screen stream timeout`)은 보정이 없던 0.3.130(12/13 08:34)에서도 발생했습니다.
- 패널 열기·닫기 지연(약 0.7~0.9초)은 아이폰이 전환을 시작하기까지 약 0.43초, 아이폰 전환 애니메이션 약 0.29초, 화면 적용 약 0.1~0.17초로 나뉩니다. 이번 버전에서 바꾸지 않았습니다.

## 0.3.150

- 업데이트가 실패한 뒤 시동을 끄면 이전 부팅의 업데이트 보류 표식(`update-held`)이 남아, 이후 모든 설치가 `existing update-handoff state is unreadable`로 거부되던 문제를 고쳤습니다(실차 2026-12-16). 다른 부팅의 표식은 진행 중인 인계로 보지 않고 `state-reset.sh` 검사로 보내며, 같은 부팅의 인계와 형식이 깨진 표식은 기존대로 처리합니다.
- 0.3.149의 화면 복구·경로 카메라 변경을 포함합니다(0.3.149는 배포되지 않았습니다).

## 0.3.149

- 폰과 HAF로 진출로가 확정된 교차로·회전교차로에서는 선택한 경로를 따라 카메라를 찾습니다. 다른 출구의 카메라는 제외하고, 오래된 폰 거리·다음 미확정 분기를 넘기지 않습니다.
- Java 대기 시간만 초과한 뒤 같은 영상의 프레임·크롭이 확인되면 제한된 시간 동안 화면 배치를 복구합니다. 네이티브 커밋과 실제 화면 크기가 맞은 뒤 입력을 재개합니다.
- 첫 디스플레이 UUID가 늦게 도착한 경우 한 번 새 세대로 복구합니다. 명령 거부·독립적인 UI 실패·오래된 프레임으로는 복구를 열지 않습니다.
- 진단 저장 시 두 지도 뱅크의 제한된 파일 목록과 속도/HD 후보 헤더를 읽기 전용으로 수집합니다(최대 8개, 각 128KiB).
- 일반 도로의 실제 게시 제한속도는 호환되는 원본 속도 레코드가 더 필요합니다. 도로 등급 기본값을 실제 제한속도로 표시하지 않습니다.

## 0.3.148

- 표시 완료 후 CarPlay 전환이 실패하면 영상 영역이 재협상되기 전에 순정 크기로 되돌리지 않습니다. 마지막 영상을 유지하고 미검증 프레임·터치를 차단하며 검증된 새 스트림에서 복구합니다. 복구되지 않으면 재연결이 필요합니다.
- 지도 TP type 3의 카메라 경고 코드를 순정 기본 테이블 값 3으로 수정합니다. 별도 안전구역 조건이 확인되지 않은 상태에서 조건부 값 6을 항상 적용하던 오류를 제거했습니다. HUD 파란 테두리와의 직접 대응은 실차 미확인입니다.

## 0.3.147

- 폰 안내 중 순정 엔진의 경로별 속도·단속·경고를 차단하고, 지도 경고가 없으면 빈 값을 보냅니다. 안내 종료·리스 만료 시 최신 순정 프레임을 복원합니다.
- 카메라는 차량과 카메라를 HAF 링크에 매칭해 연결된 접근 구간의 도로상 거리로 선택합니다. 미확정 갈림길 너머 경고는 차단하며 미지원 카메라가 유효한 경고를 가리지 않도록 합니다.
- HAF 교차로가 확정되면 갈래 도형과 화살표를 같은 지도 진출로로 적용합니다.
- 각도 누락 회전교차로는 지도 출구 번호로 복구하고, 구조화된 회전교차로의 확장 회전 타입을 지원합니다. 동률 도로명은 첫 출구로 임의 선택하지 않습니다.
- 화면은 0.3.145 크롭과 0.3.146 설치 복구를 포함합니다. 이번 버전의 추가 화면 변경은 없으며 실차 확인 전입니다.

## 0.3.146

- USB 업데이트가 APK 설치 단계에서 끊겨도 이전 패키지를 복구할 수 있게 보관하고, 실패 시 패키지 관리자 진단을 남깁니다.

## 0.3.145

- 화면 전환 중 렌더러가 변경돼도 CarPlay 영상 제출 직전에 올바른 영상 영역을 적용합니다.

## 0.3.144

- 영상 동기화 실패 시 순정 터치로 전달되는 경로를 차단했습니다.
- CarPlay 회전교차로의 비표준 각도와 HAF 지도 갈림길 화살표를 보완했습니다.

## 0.3.143

- CarPlay 진입 시 INFO 패널 상태와 복귀 직후 정지 영상의 화면 크기 전환을 보완했습니다.

## 0.3.142

- CarPlay 일반 좌·우회전의 안내 아이콘과 근거리 화살표가 명시된 회전 방향을 유지하도록 보완했습니다.

## 0.3.141 (2026-12-15, 실차 미검증)

- 두 프로젝션 앱의 초기 그래픽 클래스 접근을 제거하고 Android 소프트웨어 UI를 선택합니다.
- 화면 복귀 시간 초과 후 같은 영역 영상 및 전환 중간 크기 뒤 도착한 목표 헤더로 복구합니다.

## 0.3.140 (2026-12-15, 실차 미검증)

- V039에서 별도 VM으로 실행되는 DiPO와 PhoneProjection이 공유 그래픽 아틀라스의 다른 프로세스용 비트맵 주소를 사용하지 않도록 수정했습니다.

## 0.3.139

- V039 블루투스 인증 성공 후 CarPlay AP를 시작합니다.
- 화면 전환 시간 초과 후 같은 스트림의 목표 영역 영상으로 표시와 입력을 새로 동기화합니다.

## 0.3.138 (2026-12-14, 실차 미검증)

- **CarPlay 같은 Surface 영상 스트림 재시작 복구**: AirPlay 스트림 `SETUP` 후 `DipoActivity` Surface가 파괴되지 않은 채 새 영상 스트림으로 교체되는 경우(`stream_changed=1`)에도 스트림 재바인딩을 허용해 검은 화면(`DP_RENDER_SKIP`) 고착 및 타임아웃 폴백(`DP_FAILED`) 미복구를 수정했습니다(기존 스트림은 `retired_stream`으로 차단 유지).
- **CarPlay 동일 영역 일시정지·복귀 시 즉시 리사이즈 및 렌더 ack 진단**: 이미 커밋된 1920×720 영역에서 일시정지 후 복귀할 때 정적 화면이어도 `frame_ready`를 유지해 1280px 축소(늘어짐·터치 어긋남)로 떨어지지 않도록 보완하고, 동적 렌더 ack 실패 시 원인을 추적하는 `ack.skip` 로그를 추가했습니다.
- **무선 CarPlay iAP2 인증 실패 즉시 재시도**: `Iap2Service`에서 초기화 실패 알림(`NotiType 1/2/3/4/7/51/53`, 예: MFi 칩 경합으로 인한 `ACTION_IAP2_CONNECTFAIL`)이 오면 54초 `activation_timeout`을 기다리지 않고 즉시 세션을 정리·재시도합니다.

## 0.3.137 (2026-12-14, 실차 미검증)

- **별(★) 버튼 단축 실행 ON/OFF 추가**: 관리 앱(`Gen5W KR`)의 `단축 버튼 → 별(★) 버튼으로 Gen5W KR 열기` 스위치를 켜면 순정 `persist.sys.key.custom`을 `kr.gen5w.action.STAR_SHORTCUT`으로 설정해, 어느 화면에서나 대시보드 별(★) 버튼 한 번으로 `Gen5W KR`을 바로 엽니다. 끄거나 패키지 삭제 시 기존 별 버튼 설정을 자동 복원합니다(길게 누르기 순정 설정 화면 진입은 유지).

## 0.3.136 (2026-12-14, 실차 미검증)

- 터널 `PE_00` 표시를 HAF 지도 데이터(`ATTR_TUNNEL`) 우선으로 전환했습니다. 지도 매칭이 확정되면 문구에 `"터널"`이 없어도 터널 표시를 켜고, 지도상 터널이 아닌 도로에서는 `"OO터널 방면"` 같은 문구만으로 잘못 켜지지 않습니다(지도 미매칭 시에만 폰 문구로 폴백).
- 지하차도·고가차도 옆길 지도 매칭이 2갈래 교차로뿐 아니라 3갈래 이상 교차로에서도 인접한 단일 지하·고가 본선을 기준으로 옆길을 판정하도록 확장했습니다.
- 지도 데이터로 지하차도·고가차도가 매칭될 때도 HAF 지도 차선 보강(`lastMapMatchedLanes`)을 비우지 않고 유지해 차선 시설 비트와 함께 송신합니다.

## 0.3.135 (2026-12-14, 실차 미검증)

- CarPlay와 Android Auto에서 폰 도로명과 지도 교차로명이 모두 비어 있을 때 HUD 안내 문구가 비어 보이지 않도록 현재 아이콘에 맞는 한국어 동작 문구(`우회전`, `좌회전`, `직진`, `터널`, `유턴`, `회전교차로`, `고가/지하차도`, `고속도로 진입/진출`, `요금소`, `휴게소`, `목적지` 등)를 자동으로 표시합니다. 안내 종료 시에는 기존처럼 비웁니다.
- V039 `libExSLNavi.so` 정적 분석 근거(`GetAipKind → MakeIconId → SpdInfo → CameraSafetyAlert`)를 반영해 단속 카메라 보강 대상에 `type 1/sub 1`(신호·과속: `spd=3/alert=2`), `type 1/sub 2·3`(구간단속 시작·끝: `spd=1/alert=1`), `type 14`(시간제한 단속: `spd=7/alert=4`)을 추가했습니다. 비과속(`type 0`)은 제외를 유지합니다.

## 0.3.134 (2026-12-14, 실차 미검증)

- CarPlay가 화면 스트림 정지(타임아웃 등) 상태에서 복귀해 5초 제한으로 순정 폴백(`DP_FAILED`)에 들어간 뒤, 화면을 나갔다 들어와 새 영상 스트림이 시작되면 새 세대로 복구해 동적 분할·전체 화면을 다시 사용합니다. 네이티브 명령 오류로 실패한 세션은 기존대로 복구하지 않습니다.
- 0.3.131에서 추가한 분할 시작 시 `pixelWidth`/`physicalWidth` 강제 변경 훅을 되돌려 순정 생성 값을 유지합니다.
- iAP2가 아직 준비되지 않은 상태에서 HUD 안내·미디어 구독 재시도가 0.5초마다 반복되지 않도록 1초→2초→5초→15초→30초 지수 백오프를 적용합니다.

## 0.3.133 (2026-12-13, 실차 미검증)

- CarPlay에서 지도 보강 차선이 생기거나 사라지면 같은 휴대폰 차선 입력에도 HUD를 갱신합니다. Android Auto는 근거가 사라진 합성 차선을 지우고, 합성 차선 갱신은 안내 유효 시간을 연장하지 않습니다.
- 지하차도·고가차도에 지도 아이콘을 적용하면 추천 차선의 진입·옆길 표시도 같은 시설 정보로 보냅니다.
- 순정 내비가 해제한 카메라는 과속 상태가 바뀌어도 다시 켜지지 않습니다. 지도 보강 입력이 끊기면 어댑터가 보강 경고를 해제하고, 순정 제한속도 표시는 우선합니다.

## 0.3.132 (2026-12-13, 실차 미검증)

- CarPlay에서 다음 회전으로 바뀔 때 이전 회전과 같은 거리가 반복되면 새 아이콘을 표시하고 거리는 새 값이 들어올 때까지 비웁니다.
- 일반 방향과 추천 방향을 다른 목록으로 보내는 CarPlay 차선도 최대 세 방향까지 순정 차선 프레임으로 표시합니다.
- 지하차도·고가차도 후보가 더 가깝고 지도 속성·방향까지 확인되면 근처 일반 교차로보다 우선합니다.
- 지도 카메라 보강은 가까운 카메라도 차량 뒤에 있으면 표시하지 않습니다.

## 0.3.131 (2026-12-13, 실차 미검증)

- CarPlay를 분할 화면에서 연결할 때도 순정 생성 함수에 전체 1920px와 실제 전체 패널 물리 폭을 넘깁니다. 영상 모드, 화면 속성, 터치 범위의 기준을 맞추고 분할 보기에는 기존 1280px 영역을 씁니다.

## 0.3.130 (2026-12-11, 실차 미검증)

- 화면 전환을 승인한 뒤 늦게 도착한 렌더러 시간 표본이 같은 세션을 실패 처리하는 경쟁 조건을 수정했습니다. 대기 시간은 가장 최근 표본을 기준으로 계산합니다.
- 새 크기로 그린 프레임과 잘라낼 영역을 확인한 뒤 CarPlay 화면을 넓히거나 줄입니다. 1920×720 영상 설정 메시지만 들어온 상태에서는 크기를 유지합니다.
- 화면 전환 중 들어오는 중간 폭과 최종 영상 설정의 로그 한도를 따로 둡니다.

## 0.3.129 (2026-12-11, 실차 미검증)

- 고속도로 진입 안내는 400m 이내에서 순정 교차로 형식으로 바뀌며 회전 목록에는 IC 아이콘을 유지합니다. 지도가 직진이나 반대 방향을 가리켜도 휴대폰에서 확인한 좌우 진입 방향을 보존합니다.
- CarPlay와 Android Auto에서 지하차도·고가차도가 지도와 일치하면 회전 목록의 첫 아이콘에도 해당 순정 코드를 보냅니다. 도로명과 다음 회전 아이콘은 유지합니다.

## 0.3.128 (2026-12-11, 실차 미검증)

- 같은 CarPlay 연결 중 Surface가 내려갔다가 새 영상 스트림으로 복귀하는 경우, 목표 크기와 일치한 헤더 한 건으로 스트림을 교체합니다. 새 전환 번호를 부여하고 이전 프레임의 출처 표식을 비웁니다. 영상 로그에 스트림 변경 여부를 남깁니다.
- 지도 거리와 출구 방향이 일치하는 구간에서 지하차도와 고가차도의 진입·옆길을 순정 모양으로 보냅니다. 폰이 이미 보낸 시설 종류는 우선합니다.
- CarPlay의 고속도로 진출입 안내에 각도가 함께 오면 좌·우·가운데 순정 IC 아이콘으로 보냅니다.

## 0.3.127 (2026-12-11, 실차 확인)

0.3.126을 32GB USB(E:)로 설치한 차의 보고("화면이 그대로", "400 m 안 터널 앞에서 배 모양 아이콘")를 12/10 주행 로그와 코드로 분석해 고쳤습니다.

- **터널 앞 배 모양 아이콘**: 클러스터 아이콘 0xb0은 순정에서 **페리(배) 글리프**입니다(iAP2 maneuver 15). 0.3.123~0.3.126이 이것을 "터널 글리프"로 잘못 적고, 안내 문구에 "터널"이 있거나 지도가 터널 입구라고 한 직진 안내에 0xb0 프레임을 직접 만들었습니다. 12/10 주행 로그에는 터널 접근 두 번(18:50:45~18:51, 18:55~18:56)에 `tunnel_entrance` 매칭이 66건 있습니다. 이제 우리 쪽에서 0xb0 프레임을 만들지 않고 폰이 보낸 아이콘을 그대로 둡니다(`StockTurn`의 문구 규칙과 `CoreService.applyMapMatch`의 `tunnel_entrance`·`tunnel_upgrade` 제거). 별도 터널 표시(PE_00)는 그대로입니다. 순정에서 터널 전용 글리프가 무엇인지는 아직 확인하지 못했습니다.
- **화면이 1280x720에 그대로인 문제(분할 화면 사용)**: 12/10 주행 로그에서 `/info` 응답 반복과 스트림 SETUP이 로그 상한(16/32줄)을 먼저 채워, 협상을 결정하는 첫 SETUP 줄이 남지 않았습니다. 확인된 것은 (1) 0.3.115는 같은 경로로 협상에 성공했고 0.3.125·0.3.126은 한 번도 협상하지 못한 점, (2) 0.3.117이 SETUP 수락 조건에 `has_uuid`(표시 UUID를 이미 안다)를 추가한 점, (3) 표시 세션 코어와 그 시험은 "SETUP이 `/info`보다 먼저 올 수 있다"는 순서를 전제로 만들어졌고(`display_session.h`), 이후 스트림 SETUP 줄에는 `uuid=1`이 찍힌 점입니다. 그래서 첫 SETUP 때는 UUID가 없어 거절됐을 것이라고 **추정**해 `has_uuid` 조건을 뺐습니다. 시작 순간은 로그가 없어 직접 보지 못했고 차에서 확인한 것이 아닙니다.
- **UUID가 끝내 안 올 때의 안전장치**: 조건을 뺀 뒤 UUID가 오지 않으면 세션이 멈춘 채 프레임을 계속 건너뛰어(검은 화면) 터치도 죽을 수 있었습니다. 네이티브는 UUID를 기다리는 동안에도 전환 제한시간(5초)을 재서 지나면 순정 프레임으로 내려가고(`dp_session_uuid_wait_ok_locked`), 자바는 헤더가 있는데 7초 안에 확정되지 않으면 관리를 포기해 순정 크기와 입력으로 돌아갑니다(`DipoDisplayCoordinator.WAIT_LIMIT_MS`).
- **로그가 협상 시작을 놓치지 않게**: CarPlay 세션마다 로그 한도를 새로 쓰고(전체 상한 768줄), 협상을 제안하는 SETUP(24줄)·`/info` 응답(24줄)·스트림 SETUP(12줄)을 따로 셉니다. `/info` 줄에는 `viewAreas` 목록 포함 여부와 표시 UUID 저장 여부(`exp`·`us`)가 붙습니다.
- **USB 로거**: 주행에 쓸모없는 반복 줄(BT 상태머신·HF·A2dp 디버그, iAP2 전송 로그, SplitScreen 상태, `TccCarPlay`의 오디오 ALSA 줄)을 버립니다. 12/10 주행 로그(33.3 MB, 33.5분)로 재 보면 약 1/3이 남아 32조각(32 MiB)이 약 100분입니다. 0.3.126에 적은 "약 90분"은 틀렸습니다(그 주행 로그는 33분 분량이었습니다). 협상·화면·무선 연결 줄(`Gen5wDisplay`, `cp.*` 추적, `Gen5wWireless`, `CarPlayService`, `AAProjection`, `Gen5wPortable`, `Gen5wCore`)은 별도 `pin-00/01.log`(2조각)에 따로 보관해 긴 주행에서도 세션 시작이 밀려나지 않습니다. 12/10 로그 기준 약 150 KB/33분입니다. `cp.display.state`는 값이 바뀔 때만 적습니다.
- **시험**: 표시 세션 시험에 UUID 대기 시나리오 3건, 코디네이터 시험에 7초 감시 시나리오, 소스 순서 시험(`portable_display_setup_order.py`: SETUP 수락에 `has_uuid`를 다시 요구하면 실패), 로거 시험에 노이즈·핀 링 항목을 추가했습니다. `aa_wireless_policy.py`는 0.3.119부터 `gen5w_elapsed `가 "sed " 부분 문자열에 걸려 오탐으로 실패하던 것을 명령어 위치만 보도록 고쳤습니다.
- 미확인: 화면 문제의 원인은 위처럼 **추정**이며 이번 빌드도 차에서 확인하지 못했습니다(되면 `Gen5wDisplay setup ... beg=1`과 `cp.display.state`가 핀 로그에 남습니다. 안 되면 거기 남은 첫 SETUP·`/info` 줄이 다음 근거입니다). 09:32:19 좌→우 화살표 반전, 카메라 type 3 alert 3/6 규칙, 순정 과속 판정 규칙, Android Auto와 카카오·티맵 경로의 같은 검증은 남아 있습니다.

## 0.3.126 (2026-12-10, 실차 미검증)

0.3.124 실차 주행 로그(F: USB, 12/10 09:13~09:58)에서 지도 매칭이 거절된 경우와 로그 유실을 분석해 고쳤습니다. 매칭 43건(거절 12건 포함)은 실제 HAF 지도로 다시 돌려 확인했습니다.

- **다음 교차로를 30 m 안에서만 찾던 문제**: 첫 교차로에 폰이 말한 방향의 갈래가 없을 때(작은 연결로·일방통행 진입로) 다음 교차로를 "첫 교차로 +20 m ±10 m" 창에서만 찾았습니다. 더 먼 진짜 교차로는 못 찾고 거절했습니다(09:38 로그 5건. 폰이 278 m 앞 우회전이라 했을 때 우회전 갈래가 없는 노드 1515는 212 m, 우회전 노드 202는 77 m 뒤인 289 m였습니다). 이제 창 없이 이어 걸어 교차로를 처음 것까지 최대 3곳 보고, 폰이 말한 방향의 갈래가 있고 폰 거리와의 차이가 가장 작은 곳을 고릅니다(앞선 곳보다 10 m를 넘게 가까울 때만 바꿈). 폰이 281 m 앞이라 했을 때 55 m 모자란 226 m 지점의 노드 495가 먼저 채택되고 13 m 차이인 294 m 지점의 노드 115가 밀리던 것(09:43)도 같은 규칙으로 바로잡힙니다.
- **나란한 도로에 잘못 붙던 문제**: 가장 가까운 도로가 옆의 작은 도로이면(09:23 로그: 4 m 옆 1차로 이름 없는 도로가 5 m 옆 4차로 본선을 이겼고, 폰이 344 m 앞이라 한 Y 분기는 본선 331 m 앞에 있었습니다) 그 도로의 교차로가 폰 거리와 어긋나 거절했습니다. 가장 가까운 도로가 확인되지 않으면 8 m 더 떨어진 도로까지 최대 2개를 더 시험하고, 교차로 거리 차이가 25 m 이하일 때만 채택합니다(`MAPMATCH` 진단에 `alt=n`). 실제 위치로 다시 돌리면 본선 노드 642(331 m)에 맞습니다.
- **결과(지도 재생 시험, 차량 아님)**: 12/10 주행 43건에서 차량이 거절한 12건 중 9건이 지도와 맞았습니다(0.3.125 코드는 2건). 차량이 맞춘 31건은 25건이 같은 교차로, 4건이 폰 거리에 더 가까운 다른 교차로로 바뀌고, 2건(09:52:03·09:52:48)은 0.3.125의 분기 방향 검사로 거절됩니다(우측 분기가 직진으로 보이던 바로 그 두 건). 남은 거절 중 09:23:37(폰 143 m, 지도 234 m)은 폰과 지도의 교차로 거리가 실제로 어긋납니다.
- **USB 주행 로그 유실 줄임**: 같은 구간 로그를 맞춰 보니 폰 상태(STATUS) 70줄 중 5줄(약 7%)이 두 로그 중 한쪽에만 있었습니다. 로거가 줄마다 서브셸을 4번 띄워(`$(...)`) 차량 디버그 태그의 폭주를 따라가지 못하던 것을 없앴습니다(줄당 0번). 한 줄 길이는 300 → 700자(순정 trap 프레임 약 480자가 `speedLimitType` 앞에서 잘리던 것), 조각 수는 16 → 32개(약 90분)입니다. (0.3.127에서 정정: 12/10 주행 로그는 33.3 MB/33.5분이라 32조각은 약 32분 분량이었습니다. 약 90분은 근거 없는 숫자였습니다.)
- **로그 표시**: 카메라 값은 바뀔 때만 한 줄(`OURS trapCamera spd/alert/limit/over`, 사라지면 `none`)로 남기고, 막대 로그는 순정 값과 다를 때만 남깁니다. `TBT:` 줄에 어느 폰 안내(`idx`·`type`)로 만든 프레임인지 붙였습니다. 변환 실패(`NOTIFY_DROP`)·닫힌 연결 알림 폐기(`NOTIFY_STALE`)·진단 오류(`LOGDBG_ERR`)는 전에는 흔적 없이 지나가던 자리입니다.
- 미확인: 09:32:19에 폰 안내가 같은 번호(`curr=[24]`)인데 6 m에서 좌회전 화살표가 우회전으로 0.7초 바뀌었습니다. 50분 주행에서 이 한 번뿐이고, 그 순간의 MANEUVER 알림 3건이 두 로그 어디에도 기록되지 않아 원인을 확정하지 못했습니다(위 로그 표시가 다음 주행에서 답을 줍니다). 카메라의 type 3 alert 3/6 규칙, 순정 과속 판정 규칙, Android Auto와 카카오·티맵 경로의 같은 검증은 남아 있습니다.

## 0.3.125 (2026-12-10, 실차 미검증)

0.3.124 실차 주행 로그(F: USB, 12/10 09:13~09:58)를 분석해 고쳤습니다.

- **CarPlay 화면 크기·측면 버튼**: 차의 "분할 화면 사용"이 켜져 있으면 OEM이 스트림을 1280으로 만들고, 0.3.117부터 1280을 "순정 통과"로 돌려서 표시 모듈(`ui.resumed active=0`)이 한 번도 켜지지 않았습니다. 패널을 닫아도 화면이 1280x720에 고정된 원인입니다. 이제 1280에서 시작해도 관리 경로(영역 1 = 1280, 닫으면 1920x720)로 들어갑니다. 예전 동작이 필요하면 `/data/nemesis/gen5wkr.ui-cp-split-stock` 파일을 만들면 됩니다. 협상이 실패하면 기존처럼 순정 화면으로 내려갑니다. 실차 미검증이며 검은 화면이 재발할 위험이 있습니다(0.3.115에서는 5초 협상 실패가 있었고 0.3.121에서 고쳤으나 이 설정에서는 실행된 적이 없습니다).
- **방면 이름**: 0.3.120부터 지도 교차로 이름이 폰의 표지판 텍스트("신천동, 광명" 등)를 항상 대체했습니다. 이제 폰 텍스트가 있으면 그대로 쓰고, 비었거나 "좌회전·직진" 같은 동작어뿐일 때만 지도 이름을 씁니다.
- **우측으로 빠지는 길이 직진으로 표시**: 폰의 keep-right/left 분기(FORK_Y)가, 지도의 두 갈래가 모두 정면 ±12° 안이면 방향 0(직진 화살표)로 덮어써졌습니다(09:52:03·09:52:48 로그). 지도 주 출구가 폰이 알린 쪽으로 12° 이상 기울 때만 업그레이드하고, 아니면 분기 모양과 방향을 그대로 둡니다. `MAPMATCH` 로그에 `fork_side_kept`와 `label=`을 남깁니다.
- **카메라 출력을 순정 실측에 맞춤**: 순정 내비가 같은 주행에서 카메라 프레임을 직접 보내고 있었고(차량 로그 `STOCK updateTBTTrapInfoNew`), 그 값과 비교했습니다. 지도 type 3은 순정이 약 77~114 m에서 `speedInfoType 5 / cameraSafetyAlert 6`으로 보여 줘서 시작 거리 100 m·alert 6으로 바꿨고, type 1/sub0·type 20은 `1/1`·제한속도별 시작 거리(41~60 km/h 구간 확인)입니다. 순정 프레임이 관찰되지 않은 type 1 sub1·구간 시작/끝·type 14와 제한속도 0은 덮어쓰지 않습니다. 순정이 카메라 프레임을 해제하면(통과 직후 0~15 m) 우리 값도 즉시 끊고 같은 값은 다시 켜지 않습니다(이전 버전은 1.5~3.6초 더 표시).
- 미확인: type 3의 alert 3/6 선택 규칙, 순정 과속 판정 규칙(GPS 속도와 맞지 않는 경우 있음), 순정 해제 후 로그가 일부 유실된 구간.

## 0.3.124 (2026-12-10, 실차 미검증)

- **단속 카메라 클러스터 출력(처음)**: 순정 `libExSLNavi`와 TP 지도 파일 분석으로 확인한 값만 씁니다. 지도 파일의 카메라 종류(type/sub)는 `GetAipKind`로 엔진 종류가 되고 `MakeIconId`→`SpdInfo`로 `speedInfoType`(제한속도 있음 1/3/5/7, 없음 +1), `cameraSafetyAlert`(1,1,2,2,3,3,4,4)가 됩니다. 차량 로그의 카메라 11곳이 TP 기록과 이 표로 모두 일치했습니다(Cate 3은 TP type 3 = 종류 19 = speedInfoType 5). 과속은 `현재속도 > 제한속도`(엄격), 단위 km/h, 해제 프레임은 순정 idle 프레임(`overSpeedAlarm=3`)입니다. type 0은 순정도 버립니다.
- 경고 시작 거리는 제한속도별 210~830 m(`UpdateDynamicGuideDist` A 경로)입니다. A/B 경로 중 차량이 쓰는 쪽은 확인하지 못해 A를 추정으로 골랐습니다(B는 170~670 m). 통과 후에는 순정처럼 타이머 없이 바로 해제합니다.
- 전달 방식: 코어가 1초마다 `kr.gen5w.action.CAMERA`를 순정 내비로 보내고, 기존 trap 프레임 훅이 순정 idle 프레임에만 값을 씁니다(순정 프레임에 이미 카메라·도로 제한속도·경고가 있으면 덮어쓰지 않음, 3초 지나면 만료, 해제 시 순정 프레임 재전송).
- 미확인: 막대(barGraph)는 카메라와 무관해 건드리지 않음, 종류 18·21·5가 실제로 표시되는지, 사용자 카메라 알림 거리 설정값, 국가 코드. 실차 미검증.

## 0.3.123 (2026-12-10, 실차 미검증)

- **IC 방면 터널 모양(재수정)** (0.3.127에서 정정: 아래 "터널 글리프는 0xb0"는 틀렸습니다. 0xb0은 순정의 페리(배) 글리프이고 차에서 배 모양이 나왔습니다. 0.3.127이 0xb0 프레임을 모두 뺐습니다.): 순정 `libExSLNavi`를 다시 분석한 결과, 터널 글리프는 0xb0(RG 0x56/0x57)이고 0x5b는 지하차도 글리프(근접 시 0x2e)입니다. 그런데 "터널" 문구를 지하차도 아이콘(0x5b)으로 바꾸던 매핑이 있었고, 안내 문구에 터널 이름이 들어간 출구·회전 안내에도 별도 터널 표시(PE_00)가 켜졌습니다. 이제 "터널" 문구는 지하차도 아이콘을 만들지 않고, 터널 표시와 터널 프레임(0xb0, 방향·마스크 없음)은 직진·완만·유지·폰의 터널 아이콘일 때만 켭니다. IC 출구(0xa4/0xa5)·회전·분기는 문구와 관계없이 자기 모양을 유지합니다. 지도에서 터널 입구로 확인된 직진도 0xb0을 씁니다. 실차 미검증이며 방향 0이 선로상 0xff와 같은지는 확인하지 못했습니다.
- **`wifi_ap_on` 설치 거절 제거**: 설치기(`NEMESIS.sh`)와 `ap.sh prepare`가 `wifi_ap_on`이 정확히 0이 아니면(1, null, 읽기 실패 포함) 거절하던 것을 없앴습니다. 근거는 "순정 부팅이 핫스팟을 복원하면 부팅에 영향을 줄 수 있다"는 가설뿐이었고, 로그·시험으로 확인된 적이 없으며 순정은 개조하지 않은 차에서도 똑같이 복원합니다. 값은 보고서에 기록만 합니다. CarPlay(무선) 중 업데이트가 이 거절로 막히던 문제가 이것입니다(0.3.122에서 넣은 "1이면 0으로 내림"도 설정을 건드리지 않도록 되돌렸습니다).
- **업데이트 중 Wi-Fi 확인**: 이전 설치가 내장 Wi-Fi로 기록돼 있으면 Wi-Fi를 켰다 끄는 확인을 하지 않고 기록을 씁니다(무선 CarPlay 연결을 건드리지 않기 위해). 첫 설치만 확인합니다.

## 0.3.122 (2026-12-10, 실차 미검증)

- **HUD 지도 매칭 거절 감소**: 0.3.115 실차 로그 24건을 실제 HAF 지도로 다시 돌려, 거절 19건이 매칭되도록 고쳤습니다(남은 5건은 지도와 폰 안내가 실제로 어긋나 거절 유지). 첫 교차로에 폰이 말한 방향의 갈래가 없으면(한쪽 방향 도로 규칙 때문에 연결로가 갈래에서 빠진 경우) 다음 교차로를 최대 2번 더 봅니다. 폰 각도가 90°인데 지도 램프가 35°뿐이면, 그 방향 갈래가 하나이고 오차가 60° 이내일 때만 받아들입니다. 갈래가 둘 이상이면 이전처럼 거절합니다.
- **IC 방면 터널 모양**: 안내 문구에 "터널"이 있으면 고속도로 출구·회전 아이콘까지 방향 없는 터널 프레임으로 바뀌던 것을 직진·완만·고가/지하차도 아이콘에만 적용합니다. 지도상 터널 입구인 직진 안내는 터널 아이콘(0x5b)으로 올립니다.
- **CarPlay 중 업데이트 거절**: 이미 설치된 패키지의 업데이트에서 `wifi_ap_on`이 1이면 설치기가 0으로 내리고 다시 읽어 0일 때만 진행합니다. 새 설치와 null·읽기 실패·그 밖의 값은 이전처럼 설치 전에 거절합니다.
- 카메라 클러스터 출력은 아직 만들지 않았습니다. 순정 trap 프레임 필드 의미와 Cate 3 프레임 모양은 확인했지만 경고 시작·종료 거리와 다른 종류의 매핑은 확인하지 못했습니다(`TRAP_MAPPING.md`, 비공개 분석).

## 0.3.121 (2026-12-09, 실차 미검증)

- **CarPlay 화면이 검게 멈췄다가 5초 뒤 작게 나오던 문제**: 0.3.115 실차 로그에서 `render mode=2`(프레임 건너뜀, 검은 화면) → 5초 뒤 `ph=3`(협상 실패) → `mode=0`(순정 경로, 작은 화면)이 반복됐고 `win=1`은 한 번도 없었습니다. 렌더러의 첫 워드(ANativeWindow*)가 자바가 `ANativeWindow_fromSurface`로 얻은 포인터와 같아야만 동적 경로를 허용하던 검사가 차량 벤더 스택에서는 성립하지 않아, 협상이 시작도 못 하고 제한시간에 걸렸습니다. 이제 자바가 보이는 Surface를 갖고 있고 렌더러가 창을 가지고 있으면 동적 경로를 쓰며(crop은 프레임마다 실제 렌더러에 적용), 로그에 `same=`(포인터 일치 여부)을 남깁니다.
- 처음 제안한 표시 영역은 명령이 아니라 제안이므로, SETUP부터 첫 영상 설정(opcode 1 헤더)까지의 대기 시간은 전환 실패로 세지 않습니다. 첫 유효 헤더 도착 시 5초를 한 번만 다시 시작하며 이후 헤더가 제한시간을 늘리지 않습니다.

- 순정 지도의 단속 카메라 레이어(`VIT_KOR_LE_TP.hafaip`, FORMAT 02.01.07) 읽기 전용 리더 `HafAipCameraReader`를 추가했습니다. 알 수 없는 버전·좌표 종류·범위 이상은 모두 닫힌 실패로 처리하고, 파셀 4개 LRU 캐시로 메모리를 제한합니다. PC에서 실제 지도 파일로 3,000건의 id·종류·제한속도·방위가 별도 파이썬 디코더와 모두 일치함을 확인했습니다.
- 카메라 출력은 **섀도 모드**입니다. 진행 방향 400 m 안의 가장 가까운 카메라를 `CAMERA_SHADOW` 로그(종류·id·제한속도·거리·방위 차이·속도)로만 남기며, 클러스터에는 아무것도 쓰지 않고 좌표도 저장하지 않습니다. 순정 경고 채널은 건드리지 않습니다. 실차에서 순정 경고와 대조한 뒤에만 출력을 만들 예정입니다.
- 실제 지도(KOR.19.47.63.000.511.0)로 `HafMapReader`를 돌려 카메라 3,000곳 전부 도로에 매칭됨(횡오차 중앙 0.08 m, 방위 차이 중앙 3.8°)을 PC에서 확인했습니다. 교차로 안내·차선 화살표의 정답 대조는 하지 않았습니다. 실차 미검증.

## 0.3.120 (2026-12-09, 실차 미검증)

- CarPlay 표시 영역을 확인할 때 Surface의 크기와 상위 컨테이너의 실제 크기를 함께 검사합니다. 전환이 중단되거나 세션이 끝나면 변경한 순정 레이아웃을 복원합니다.
- CarPlay와 Android Auto HUD의 회전 목록 및 교차로 이름에 순정 HAF RGFrame 이름을 반영합니다. 지도 매칭이 켜져 있고 이름을 확인하지 못하면 이름을 비워 둡니다.

## 0.3.119 (2026-12-08, 후보·실차 미검증)

- **V039 VM 부팅 정지·`android_reset` 근본 원인 2건 수정**:
  - **래퍼 조기 PID 보고(`hook.c`, `wrap-*.sh`, `wrap-common.sh`)**: KitKat 비디버그 앱(`mm->dumpable=0`)에서 `wrap-*.sh`의 `/proc/$$/fd/$fd` 쓰기가 `EACCES`로 조용히 실패해 Zygote(`system_server` main 및 AMS 락)가 `JNI_CreateJavaVM`·`-Xint`·`DexOpt` 완료 시까지 블록되던 결함을 수정했습니다. `/proc/$$/fd/$fd` 미보고 시 `GEN5W_WRAPPER_PID_FD`를 `libgen5whook.so` 생성자로 넘겨 `environ` 정리 직후 `fstat(S_ISFIFO)` 검증 후 즉시 4바이트 빅엔디안 PID를 파이프에 기록·닫고 `WrapperInit` 인자에는 `0`을 전달합니다.
  - **부팅 중 서비스·`bootguard` 경합 해소(`bootguard.sh`, `persistent-start.sh`, `debug.sh`, `ui.sh`, `timer.sh`, `quiet.sh`, `drivelog.sh`, `rescue-watch.sh`)**: `bootguard.sh`에 `renice 10`과 10초 폴링을 적용하고, `persistent-start.sh`가 `sys.boot_completed=1`·`init.svc.zygote=running` 확인 후 `/data/nemesis/gen5wkr.boot-ready`에 `boot_id`를 원자적으로 기록하도록 단일 폴러화했습니다. `debug.sh`(부팅 중 `logcat` 2중 기동 차단)·`ui.sh`·`timer.sh`·`quiet.sh`·`drivelog.sh`는 실운영에서 `boot_id` 마커(30초 폴백) + 부하 안정화(`/proc/loadavg`) 이후에만 동작하며, `rescue-watch.sh`는 5초 주기로 동작합니다.
- 0.3.118 독립 코드 리뷰에서 확인된 결함(B1–B11) 및 근거가 확인된 위험(R1, R3, R4, R6, R8)을 수정했습니다. 실차 및 실제 휴대폰 검증은 아직 대기 중입니다.
- **게이지 막대(B1)**: `com.mnsoft.navi`가 주행 중 실제 호출하는 `updateTBTTrapInfoNew(NaviTbtTrapInfo)`를 리플렉션으로 훅해 `barGraphLevel`만 교체하고 속도 제한 등 나머지 필드는 원본 그대로 보존합니다. 막대 변경·안내 종료·순정 전환 시 UI 스레드를 막지 않고 전용 데몬 스레드로 비동기 재전송/복원하며, `PHONE_GUIDING` 수신자 `PERM_HUD_INPUT` 권한 검사를 유지합니다.
- **무선 AA AP·방화벽(B2, B3)**: `V039RelayCoordinator.ensureAa`가 CarPlay 전용 `candidate`/`BtRelaySession.generation()`에 막혀 100% 실패하던 문제와 비동기 상태 경합, 유선·CarPlay 전환·종료 시 `stopAa` 누락을 수정했습니다. `ApBroker`(UID 1000)는 `CAP_NET_ADMIN` 없이 `iptables`를 직접 실행하지 않고 상태 파일로 요청하며, root `session.sh`가 순수 `mksh`로 `-P INPUT DROP` 및 AP IP 확인 시에만 `--syn` 제한 없는 TCP 40515 허용 체인(`GEN5W_AA_IN`)을 멱등하게 동기화/해제합니다.
- **AA 레거시 브리지·포커스·차선(B4, B5, R1)**: `NavigationStatus` 레거시 콜백의 `"distance"` `long` 타입 일치, `NextTurnEnum`/`TurnSide`/`turnAngle` 매핑 교정(온램프/오프램프/분기/U턴/원형교차로/페리/목적지), `GalReceiver.sendNavigationFocusState(NATIVE)`·`destroy()` HUD 초기화 훅을 추가했습니다(`PERM_HUD_INPUT`은 순정 `ActivityManager` UID 1000 예외 및 `HKMC_GPM` `sharedUserId=android.uid.system` 확인으로 유지). `CoreService.acceptModernAa`는 `aaLanesFromPhone`을 구분해 1Hz `0x8007` 갱신이 `SLN1` 병합 차선을 지우지 않도록 하고, 다음 회전 전환 시 HAF 폴백이 즉시 동작하도록 순서를 교정했습니다.
- **HAF 지도·원형교차로·화면·주행 로그(B6–B11, R3, R4, R6, R8)**: `HafMapReader`의 `ny0`→`ny1` 오타, `0x1011` 버스전용차로 비통행(`poss=3`) 유지(빈 슬롯으로 전체 차선 막대를 버리지 않음), `(base11 << 16) | ext16` 마스크 및 확장 마스크 fail-closed, `StockIdleLaneMerger` `k < n` 경계, AA 시계방향 원형교차로(`43/44`)·continuation 범위·부호 있는 `exitAngle`을 수정했습니다. `DipoDisplayBindings` 1920→1280 분할 복귀 시 `prepareLegacy()` 호출과 `deleteInFlightTicket` `try/finally` 정리 및 `LOCK` 밖 `Hook.original` 호출을 반영했고, `drivelog.sh`의 `sed` 제거 및 스냅샷 비치명화, 실험용 AA 동적 화면 전환 UI 토글 숨김, `ProjectionConsentAdapters` 비무선 조기 반환 순서 교정을 완료했습니다.

## 0.3.118 (2026-12-07, 후보·실차 미검증)

- V039 무선 Android Auto 후보가 관측되면 Match-Mode AP를 `ConnectivitySSID/ConnectivityPSK`, mode 2로 fail-closed 기동하고 후보 수명 동안 유지·해제하도록 분리했습니다. 기존 CarPlay broker 경로와 유선 AA(AOAP VID `18d1`) 판정은 보존합니다. `AAProjection`, `GalReceiver`, `GPM`, `Gen5wPortable` 로그와 bounded `iptables -S`/`ip addr`/`dumpsys wifi` snapshot을 추가했습니다.
- GPM USB storage guard seam을 `ContextImpl.startService`로 맞추고, AA navigation fixture의 `VehiclePose` source 누락을 수정했습니다. AA ready 재전송, TCP 40515 허용, ETA/목적지 API와 3rd-turn 확장은 V039 호출 ABI·실차 INPUT 정책 증거가 더 필요해 보류했습니다.
- V039 순정 `updateTBTTrapInfo`의 12번째 인자(`barGraphLevel`)만 현재 CarPlay/Android Auto 전화 길안내 bar로 대체하도록 navi wrapper seam을 추가했습니다. 순정 trap frame의 속도 제한·단위·경고 필드는 보존하며, 마지막 순정 frame이 없거나 phone bar가 5초 이상 오래되면 전송을 발명하지 않고 순정 값을 통과시킵니다.
- CoreService는 기존 `PHONE_GUIDING` lease broadcast에 TBT bar를 함께 전달하고, 안내 종료에는 bar 0을 전달합니다. 실차에서 Naver/Kakao/Tmap 및 CarPlay/AA 결과는 아직 검증하지 않았습니다.

## 0.3.117 (2026-12-06, 후보·실차 미검증)

- DiPO `create/delete`에서 OEM 호출을 lifecycle lock 밖으로 이동하고 세대 ticket으로 예약·완료 상태를 보호해 장시간 OEM 호출이 다른 화면 lifecycle을 막지 않도록 수정했습니다. 기존 stock enum/FPS·delete 순서와 예외 전달은 유지합니다.
- V039 Android Auto `NavigationStatus.init`에서 stock `IMAGE` 광고를 `ENUM`으로 바꾸는 seam을 유지했습니다. 광고를 여는 GPM ODEX patch는 유지하되, `GpmNaviTBTManager`의 TBT/sub/trap/alive/operation cluster writes는 exact-method hook으로 억제하고 `NavigationStatus` legacy callbacks를 CoreService로 전달해 CoreService를 AA cluster single writer로 만들었습니다.
- HMG-API `AaTurns`와 stock/HUD evidence에 맞춰 AA가 자체 `updateTBTTrapInfo` reset을 보내지 않도록 했습니다. trap은 stock navigation의 speed-limit/sign/bar 데이터 영역으로 남기며, AA 종료·native focus 복귀·disconnect는 CoreService가 표시를 비우고 stock navigation에 ownership을 돌려줍니다.
- HAF/AA 아이콘·차선·stale SLN1·reroute/reset 경계를 순정 근거에 맞춰 보정하고, 1280 split은 순정 경로로 통과시켰습니다. 비순정 Stop backend 무한 재시도와 default-off display hook 설치를 제거했습니다.
- AA 동적 INFO resize, M9 focus clear, 0x8009 capability advertisement, guide-distance 공식, Kakao 원인은 실차/프로토콜 근거 부족으로 안전 동작을 유지합니다. 차량 검증은 아직 대기 중입니다.
- V039 VM(1 vCPU): 설치 성공(패치 99개 검증). 설치 후 재부팅에서 system_server 지연 → OEM `android_reset`이 관찰됐으나, 실차에서 정상인 0.3.115도 같은 VM에서 동일하게 재현되어 VM 속도 한계로 분류했습니다. 실차 부팅은 별도 확인이 필요합니다.

## 0.3.116 (2026-12-06, 후보·실차 미검증)

- V039 stock HAF one-way 방향, parcel 계층/seam·RG 차선 경계와 map-match 예외/정확도 검사를 보강하고, map-derived HUD sideStreet/direction/lanes는 일치·신선한 pose일 때만 전송하도록 fail-closed 처리했습니다.
- CarPlay/AA 차선 렌더 순서와 SLN1 stock idle lane UID·epoch·clear 처리를 수정하고, AA 빈 lane 덮어쓰기·합성 exitAngle을 제거했습니다. AA roundabout/ferry 및 큰 lane/step 입력은 stock 근거 범위 안에서 보존·절단합니다.
- CarPlay consent는 검토된 무선 팝업만 자동 처리하고, touch reflection 실패는 순정 경로로 폴백하며, split video는 순정 enum을 유지합니다. 0x800A/0x8012는 GAN1 TBT 소켓으로 전달하지 않습니다.
- 실차에서 Naver Map·Kakao Navi·Tmap의 CarPlay(iAP2)/Android Auto HUD·lane·touch 결과는 아직 검증하지 않았습니다.

## 0.3.115

- Fix the native RendererIf::_setCrop(int,int,int,int) hook ABI: preserve all four inclusive coordinates in baseline and dynamic paths instead of forwarding a rectangle pointer. Host forwarding regression and original V039 ARM crop verification cover the boundary; causation of the reported vehicle restart remains unconfirmed.
- USB wire logging now requests main/system buffers and native fatal/backtrace, ActivityManager process death, low-memory and Telechips error tags so a future restart retains its cause.
- Vehicle/iPhone validation pending.

## 0.3.114 (2026-12-04)

- Accept view-area SETUP before the display UUID query; defer presentation/input until UUID and Surface are available, retaining an early video config header. Start the transition deadline at presentation readiness instead of timing out while awaiting display identity.
- Re-arm guidance subscription after authentication and stale-route expiry even if the prior epoch was confirmed. Preserve pending Stop/Start restoration and renew the bounded retry budget.
- Add numeric debug snapshots of managed/native display state at lifecycle, panel and update boundaries for diagnosis after USB insertion.
- Host/ARM fixture and USB delivery checks are separate from actual iPhone/vehicle verification; this release does not assert the reported field failures are resolved.

## 범용판 v0.3.113 (2026-12-04, 실차 미검증)

- HUD 구독 복구 중 Stop 이후 확인 메시지가 와도 Start를 생략하지 않습니다. Start 거절/예외는 동일 Start를 다시 시도하며 불필요한 Stop을 추가하지 않습니다. Stop 응답 유실 시에도 복구 의무를 보존하며, 순정 HUD가 중간에 활성화돼도 이미 보낸 Stop의 Start 복구는 완료합니다(순정 출력 소유권은 유지).
- 빈 차선 삭제와 불완전 maneuver를 안내 수신 완료로 오인하지 않습니다. Core는 현재 maneuver가 실제 파싱·선택된 후 복구 완료를 판단하며, listener 등록 뒤 1초 추가 지연을 없앴습니다.
- CarPlay 동적 협상이 성립하기 전에는 창 크기만으로 Surface를 확대하지 않습니다. 영상과 순정 터치 좌표계가 어긋나는 경로를 제거했습니다.
- INFO 열림 상태는 V039 SplitScreenManager.isSplitScreenOn()으로 확인합니다. decor가1920으로 유지돼도 실제 패널이 열리면1280을 요청합니다.
- 크기 변경(surfaceChanged)은 실제 Surface 생성/삭제와 구분해 전환 중 header/frame serial을 다시 초기화하지 않습니다. INFO split/full 반복·입력 취소·새 Surface 생성 경계를 회귀 검증합니다.
- 실제 iPhone·차량에서 선행 안내 HUD 및 영상/터치 왕복 성공 여부는 별도 확인이 필요합니다. 0.3.112의 설치/복구·USB 보고서 내성 수정은 유지합니다.

## 범용판 v0.3.111 (2026-12-02, 후보·실차 미검증)

- **V039 순정 지도(HAF v4) 개별 차선 화살표(`GetLaneInfo` / `RGFrame`) 완전 구현 (`HafMapReader`)**:
  - `libExSLNavi.so`(`ParcelGetRGFrame_k`, `CSubLinkUnit::GetObj`, `GetRGFrameRecord`, `GetBaseAttHeader`, `GetDirInfo`, `GetDirRecordByCnt`, `CHafkParcel::GetLaneInfo`) 역공학 기반으로 서브링크별 `fwdGuideOff`/`bwdGuideOff`와 `stDirInfo`/`stDirRecord`를 직접 해독해, 고속도로·국도·시내 교차로의 차선별 화살표 방향과 포켓 차선 수(`1~8`차선), 전용차로(`0x1011`) 제외를 파싱합니다.
  - `HudMapMatcher`에서 일반 교차로(`HWY_ARTERIAL` 등)까지 `0xF1` 차선 합성을 확장해 폰 내비와 순정 유휴 차선(`SLN1`)이 모두 비어 있을 때 계기판에 차선별 안내 화살표를 표시합니다.
- **미갱신/신규 도로·구형 지도 충돌 방어 강화 (`HudMapMatcher`)**:
  - 스냅 반경(`35m→25m`), 진행 방향 오차(`45°→40°`), 최소 신뢰도(`0.35→0.45`), 분기 허용 각도(`55°/65°→45°/55°`)를 강화하고 ① 반대 방향(`좌↔우`) 차단, ② 회전교차로↔일반 교차로 불일치(`rotary_mismatch`) 차단, ③ 구형 지도에 신규 분기/램프가 없는 경우(`stale_no_branch`) 차단, ④ 폰이 우/좌회전을 요구하는데 구형 지도에 직진 화살표만 남아 있는 경우 차선 합성을 중단하고 순정 폰 내비 출력으로 안전 폴백(fail-closed)합니다.
- **지도 매칭 기본 켜짐 및 전 기능 차량 내 ON/OFF 스위치 개방 (`versionCode=46`)**:
  - `HudSwitch.isMapMatchEnabled` 기본값을 켜짐(`hud-map-match-off` 부재 시 활성)으로 전환하고, `순정 내비 유휴 차선 패스스루`(`hud-idle-lane-off`)·`순정 지도(HAF) 차선 화살표 보강`(`hud-haf-lane-off`) 스위치를 추가했습니다.
  - `CarPlay 동의 팝업 자동 닫기`(`cp_consent`, `gen5wkr.ui-cp-consent-off`)를 시동 안내창 타이머(`timer`)에서 완전히 분리하고, `CarPlay 연결 시 자동 화면 진입`(`cp_autolaunch`), `CarPlay 동적 화면 전환 (1280↔1920)`(`cp_display`), `USB 주행 로그 자동 기록`(`drivelog`)까지 `ui.sh` ↔ `StatusModel` ↔ `SwitchRequest` ↔ `MainActivity` + `I18n`에 독립 토글(모두 기본 켜짐)로 추가했습니다.

## 범용판 v0.3.110 (2026-12-02, 후보·실차 미검증)

- CarPlay 최초 연결 동의 팝업(`AlertDialogActivity`, `INIT_POPUP`) 자동 스킵 누락 및 다이얼로그 포커스 판정 수정 (`versionCode=45`):
  - 실차 로그(`wire-02.log:5999~6089`, `wire-05.log:6586~6638`, `wire-06.log:138~144`)에서 실제 CarPlay 동의 팝업이 `WirelessAlertDialogActivity`가 아닌 `com.daudio.app.phoneprojection.popup.AlertDialogActivity`로 표시됨을 확인하고, `ProjectionConsentAdapters.java`에 `AlertDialogActivity.a(boolean, boolean, int)`(`init==true && kind==1`, `ad.Io` 다이얼로그, `b.isSupportWirelessCarPlay()`에 따른 `-2`/`-1` 버튼 매핑) 훅과 `dialog.getWindow().getDecorView().hasWindowFocus()` 확인(`hasDialogFocus`)을 추가했습니다.
  - `tests/portable_dalvik/ProjectionConsentVmTest.java`(2개 훅 검증) 및 `tests/portable_projection_consent.py`(`AlertDialogActivity` 2페이지 무선/1페이지 비무선·다이얼로그 창 포커스·일반/AA 제외·롤백)를 확장해 검증했습니다(실차 미검증).

## 범용판 v0.3.109 (2026-12-02, 후보·실차 미검증)

- `0.3.107`/`0.3.108` 실차 로그(`wire-02.log`, `wire-05.log`, `wire-06.log`) 및 GPT(`gpt-6.1-sol`) 정밀 진단 기반 CarPlay 검은 화면·세션 끊김·우측 여백 수정 및 원샷 진단 보강 (`versionCode=44`):
  - `tools/portable/dalvik/display/display_native.c`: `classify_render()`를 도입해 `BASELINE`(미협상 또는 `DP_FAILED`·`DP_STOPPED`), `DYNAMIC`(협상 완료 + 출처/지오메트리 일치), `SKIP`(활성 협상/전환 중 일치 대기) 3경로로 분리했습니다. 미협상이나 협상 실패 후에도 `SkipRender()`로 영상을 차단하지 않고 순정 렌더링으로 자동 폴백합니다.
  - `tools/portable/dalvik/display/display_session.h`, `display_session.c`: `feature_offered`/`offer_area`를 추적해 `SETUP` `features` 제안 기록을 `uuid` 발견 여부와 분리하고, 세션 종료/삭제 시 함께 초기화합니다.
  - `tools/portable/adapters/src/kr/gen5w/portable/DipoDisplayCoordinator.java`: `visible && !negotiated` 5초 타임아웃 기반 `reject()`를 제거하고 `isDynamicManaged()` 상태를 추가했으며, 미협상 기본 모드에서도 `decor` 크기(`1920x720` / `1280x720`)에 맞춰 `SurfaceView`를 정렬합니다.
  - `tools/portable/adapters/src/kr/gen5w/portable/DipoDisplayBindings.java`: `SurfaceView.INVISIBLE` 숨김 및 파괴적인 `initialLegacyFallback()`(`DipoService.bP()`/`bO()`) 자동 재연결 경로를 제거하고, `!isDynamicManaged()` 상태에서 터치를 순정 OEM 경로로 통과시킵니다.
  - `display_native.c`, `display_jni.c`, `DipoDisplayBindings.java`, `DipoAdapters.java`, `drivelog.sh`, `debug.sh`: `DebugTrace.enabled()`와 무관하게 `Gen5wDisplay` 태그로 주요 네이티브/자바 경계를 상한 제한 기록하고 `DL_FILTER`/`capture_focus`에 포함했습니다.

## 범용판 v0.3.108 (2026-12-01, 후보·실차 미검증)

- `0.3.107` 실차 주행 로그(`wire-02.log:4943~4999`) 기반 P0 `Iap2Service` 크래시 긴급 수정 및 진단 보강 (`versionCode=43`):
  - `tools/iap2-lane-native/entry.S`: `iAP2ControlLaneGuidanceInformation`(`0x23638`)에서 `0x5204` `CPL1` 프레임을 송신한 뒤 깨진 순정 본문(`0x2363d`, 4바이트 미구현 스텁 `0x22cd0` 호출 경로)으로 점프하던 분기를 제거하고, 즉시 `r0=0`으로 호출자에게 정상 리턴(`pop.w {r4..r11, pc}`)하도록 수정(`packages/core/bin/iap2-lane-patch` 재생성, Unicorn `0x2363c` 미진입 검증 추가).
  - `app/src/kr/gen5w/core/CoreService.java`: `route.start` 시점에 부팅 시 초기화된 `MAPMATCH_INIT` 요약(`haf=... pack=...`)을 재출력해 주행 로그에서도 순정 HAF 접근 가능 여부를 바로 확인할 수 있도록 보강.
  - `tools/portable/dalvik/display/display_jni.c`, `DisplayNative.java`, `DipoDisplayBindings.java`: `DisplayNative.prepare()`가 `0`(순정 폴백) 또는 스킵(`decision 1/2`)을 반환할 때 `cp.display.prepare(0, reason, width)` 및 `cp.display.skip(decision, width, height)` 트레이스를 기록.

## 범용판 v0.3.107 (2026-12-01, 후보·실차 미검증)

- 순정 V039 HAF v4 HUD 매칭 정밀 연동 고도화 (`versionCode=42`):
  - `RoadGraphSource`에 서브링크 속성 비트마스크(`ATTR_TUNNEL`, `ATTR_OVERPASS`, `ATTR_UNDERPASS`, `ATTR_BRIDGE`, `ATTR_ROTARY`) 및 `EdgeMatch.linkAttrs`/`NodeSpokes.outgoingLinkAttrs` 추가.
  - `HafMapReader`에서 `CSubLinkUnit` `sW1` 비트(`9/10/11/12`)와 로터리 링크 타입(`linkType == 9 || 13`, `CHafParserLink::GetType`)을 추출하고, 최대 28홉(`GetSideStreetRotaryLinks` 동일 상한) 회전교차로 링 추적(`buildRotarySpokes`)과 링 중심→출구 방사형 방위각 계산 구현.
  - `HudMapMatcher`에서 회전교차로 아이콘(`0x60..0x6b`, `0xc0..0xcb`) 기대 각도·출구 번호(`roundaboutExit`) 순서 매칭·스냅 도로명 조회(`snapRoadName`)·`exitTunnel` 전파 지원.
  - `CoreService`에서 ① 폰 `exitAngle` 미제공 시 HAF 실형상 `directionType` 보정, ② `DISPLAY_ROTARY_CCW`/`DISPLAY_ROTARY_CW` 및 `DISPLAY_FORK_Y`→`DISPLAY_TURN` 업그레이드, ③ `DISPLAY_UNDERPASS_*` 터널 출구 정제(`UNDERPASS_ENTRY_LC`), ④ 폰 내비 도로명 공백 시 HAF 도로명 폴백(`updateTPCrossroadName`) 연결.
  - `HafMapReaderTest`·`HudMapMatcherTest` 확장 및 공식 V039 실지도(`KOR.19.47.63.000.511.0`) 울산 신복·태화·공업탑 로터리·강남대로 실형상 각도 검증 통과 (실차 미검증).

## 범용판 v0.3.106 (2026-12-01, 후보·실차 미검증)

- 순정 V039 내비 지도(HAF v4, `VIT_KOR_LE_3D.hafp/.hafp01/.hafp02`) 온디바이스 직접 파서(`HafMapReader`) 구현 (`versionCode=41`):
  - 공식 V039 `navi_backup.tar1~2` + `libExSLNavi.so`(`hafp_v4::*`) 역공학 검증 기반으로 `Lv7` 3단 `mParcelId` 셀 인덱스, 3분할 `.hafp/.hafp01/.hafp02` 다중 볼륨 I/O, 섹션 1 zlib 복원, `stRoadDistHeader` 버킷, `CRoadUnit_k` UTF-16LE 도로명(`MAINMAPDISTHEADER_TEXTPTR`), `CSubLinkUnit` 16B 확장(`sNode`/`eNode`/일방통행 `ow`/차량 제외 `linkType=0xb`), `i16 (x,y,z)` 형상 정점, 4-파셀 LRU 캐시(`LinkedHashMap`), 파셀 경계 심(seam) 폴백 및 18m 현 방향각 스무딩을 순수 Java 7(Android API 18+ 호환)으로 구현.
  - `CoreService`에서 `HudMapMatcher(hafMapReader, compactMapPackReader)` 순으로 연결해 차량 내 순정 HAF 읽기 가능 시 별도 맵팩 없이 순정 지도로 즉시 교차로 15방위 매칭(불가 시 `CompactMapPackReader` 폴백), `onDestroy()` 시 리더 정리.
  - `tools/portable/usb-collect/NEMESIS.sh`의 `map-probe` 경로를 `/oem_data/map_index.cfg`, `/storage/navi(2)/navi/DATA/NATION/KOR`, `MapDataVersion.bin`, `MAPMODULE.bin`, `VIT_KOR_LE_3D.hafp` 헤더(256 KiB 상한)로 교정.
  - 합성 멀티볼륨 단위 테스트(`HafMapReaderTest`) 및 공식 V039 실지도(`KOR.19.47.63.000.511.0`) 6개 권역(서울 강남·판교 IC·인천·대전·부산·제주) `snap`·강남대로→테헤란로 `HudMapMatcher`(`0x805`) 호스트 검증 통과 (실차 미검증).

## 범용판 v0.3.105 (2026-12-01, 후보·실차 미검증)

- **유선(USB) CarPlay 차선 안내(`0x5204`) 네이티브 패치(`tools/iap2-lane-native`, `bin/iap2-lane-patch`)**: V039 `libiap2session.so`의 미구현 `iAP2ControlLaneGuidanceInformation`(`0x23638`) 경로를 PIC ARM Thumb 네이티브 프로듀서로 구현하고 `0x30c80` 테이블의 `0x5202→0x5204` 오타를 교정해, 유선 USB CarPlay에서도 `0x5204` TLV를 소켓(`CPL1`)으로 추출하고 `CoreService` 계기판 차선(`0xF1`)까지 연결합니다(`prepare.sh`/`package-post.sh`/`candidate.py`/`artifact.py` 통합, Unicorn ASLR·패키지 회귀 통과, 실차 미검증).
- **Android Auto INFO 동일 세션 동적 화면 전환(`1240×720 ↔ 1920×720`, `tools/aa-native`, `aa_display_native.c`, `GpmDisplayCoordinator`)**: `libautoreceiver_infobank.so`의 `MediaSinkBase::routeMessage`(`0xb532c`)에서 `0x800A`/`0x8012` 응답을 가로채 `MessageRouter::sendUnexpectedMessage`를 차단하고, Dalvik JNI(`DisplayNative`)에서 `_ZTV9VideoSink` 슬롯 7(`routeMessage`) 후킹·`0x8009 UpdateUiConfigRequest` 송출·`1500ms` ACK 타임아웃 롤백·전환 중 터치 게이트를 구현했습니다. 차 화면 HUD 설정의 `"AA 동적 화면 전환 (시험, 재부팅 필요)"` 토글로 켜고 끕니다(기본 꺼짐, 실차 미검증).
- **오프라인 지도 매칭 HUD · 순정 유휴 차선(`0xF1`) 패스스루 · 5Hz GPS/DR · USB 지도 프로브**:
  - `NaviAdapters.dropOneArg`→`StockLaneForwarder`(`SLN1`)→`StockIdleLaneMerger`→`GuidanceSession`/`CoreService` 경로로 폰 안내 중 phone 차선(`0x7a`/`CPL1`/AA)이 8초 이상 없을 때 억압된 순정 `0xF1` 차선을 폰 회전 방향으로 재강조해 계기판에 표시합니다(폰 실제 차선이 항상 최우선).
  - `VehiclePoseTracker`(5Hz GPS/DR, `ACCESS_FINE_LOCATION`)와 순수 Java 오프라인 지도 매칭 엔진(`app/src/kr/gen5w/map/*`: `G5M1` 공간 그리드 리더 `CompactMapPackReader`, `HafMapReader` 읽기 전용 프로브, `HudMapMatcher` 15방위 `sideStreet` 및 고속도로 `turn:lanes` `0xF1` 합성) + PC 맵팩 컴파일러(`tools/map-pack/build_map_pack.py`)를 구현했습니다. 차 화면 `"지도 매칭 HUD (교차로·고속도로 차선)"` 토글(기본 꺼짐)이 꺼진 상태에서는 `MAPMATCH:` 섀도 로그만 기록합니다.
  - 로그 수집 스크립트(`tools/portable/usb-collect/NEMESIS.sh`)가 `/storage/navi(2)/navi` 권한 및 `MapDataVersion.bin`, `MAP/MAPMODULE.bin`, `MAP/NATIONINFO.bin` 앞 `256 KiB`를 `$OUT/map-probe/`로 수집(`GEN5W-MAP-PROBE`)합니다.

## 범용판 v0.3.104 (2026-12-01, 후보·실차 미검증)

- **무선 CarPlay 차선 안내(`0x5204`) 우회 파싱 구현(`Iap2LaneTap`/`Iap2LaneSender`/`Iap2WireLaneParser`)**: `/system/lib/libiap2session.so`를 순정 상태로 유지해 길안내 시작 시 `Iap2Service` 크래시(`DeadObjectException`)를 방지하면서, `RelayBridge.fromCarPlay()`를 지나는 무선 iAP2 Link Layer 패킷(`0xFF 0x5A`, 체크섬 검증, SYN 재동기화/중복 시퀀스 제거)에서 `0x5204`(`LaneGuidanceInformation`)만 추출해 `CoreService` 소켓(`CPL1`)으로 전달하고 `0xF1` 차선 프레임으로 변환합니다(호스트 테스트 통과, 실차 미검증).
- **Android Auto INFO 디스플레이 컨트롤러·관측기(`GpmDisplayCoordinator`/`GpmDisplayProbe`)**: V039 `libautoreceiver_infobank.so`(GAL `1.4.1`)에 연결 중 해상도 재협상 메시지(`UpdateUiConfig`)가 없음을 전제로, `HKMC_GPM`에 대해 분할(`1240×720`+여백 `680`)·전체(`1920×720`)·저해상도(`800`) 터치 스케일 및 `sameSessionResize=false` 정적 한계를 명시·관측합니다(화면 확대 stretch 위장 및 몰래 재연결 금지).
- **3km 밖 원거리 회전 숨기기 UI 토글(`HudSwitch`·`MainActivity`·`TurnFrame`)**: 차 화면 HUD 설정에 `"3km 밖 원거리 회전 숨기기"` 스위치를 추가했습니다. 기본(꺼짐)은 먼 IC·분기 아이콘을 미리 표시하며, 켜면 순정 내비처럼 3km 초과 구간을 직진(`0x41`)·2차 아이콘 숨김으로 즉시 재출력합니다.
- **폰네비 선행 길안내 후 CarPlay 연결 시 초기 TBT 보완(`GuidanceParser.isActiveData`·`CoreService`)**: `type=5`(`cp5`) 연결 시 불필요한 `1초` 초기 대기를 없애고, 비안내/대기 `state=0` 상태 패킷으로는 `GuidanceRequest`의 `Stop+Start` 복구 타이머를 조기 종료하지 않도록 `isActiveData` 필터를 적용했습니다(실차 재확인 필요).
- **Android Auto 신형 HUD 보강 및 5GHz USB 동글 검증**: `AaNavigationParser`에서 `TYPE_DEPART(1)`을 직진(`0x41`)으로 매핑해 출발 직후 공백을 없애고, `AaNavigationState`에 `0x8007 currentRoad` 도로명 폴백과 3km 임계값 기반 차선 아이콘 정합을 추가했습니다(호스트·동글 프로파일/타깃·백엔드 검증 통과, 실차·실물 미검증).

## 범용판 v0.3.103 (2026-12-01, 후보·실차 미검증)

- **CarPlay 길안내 시작 시 연결 끊김 수정(0.3.102 `lane` 패치 비활성화)**: 실차 주행 로그(`F:\GEN5W-DRIVELOG\wire-05/06/13.log`)와 V039 순정 `/system/lib/libiap2session.so` 디스어셈블리 결과, 순정 `iAP2ControlLaneInformationGroup`(`0x22cd0`)이 미구현 4바이트 스텁(`movs r0, #0; bx lr`)이어서 `0.3.102`의 `0x5204`(`lane`) 패치를 켜면 첫 `LaneGuidanceInformation` 패킷 수신 즉시 `Iap2Service`가 죽고(`DeadObjectException`) CarPlay가 끊김을 확인했습니다. 이에 기본 설치 목록(`package-post.sh`, `prepare.sh`)에서 `lane`을 제외해 `/system/lib/libiap2session.so`를 순정 상태로 유지하며, `0.3.102` 롤백·복구 allowlist 및 기존 유닛 테스트 지원은 그대로 보존합니다.
- **폰네비 선행 길안내 후 CarPlay 연결 시 iAP2 RouteGuidance 요청 지연 단축**: iAP2 인증/식별 완료(`what 0/5`) 즉시 `0ms`로 `StartRouteGuidanceUpdate`를 보내고 컴포넌트 탐색(`2000ms→500ms`) 및 무응답 `Stop+Start` 복구 첫 대기(`6s→2s`, `2s/6s/15s`)를 앞당겨 연결 직후 차량 측 구독 지연(`1s+` 제거)을 줄였습니다(단, 연결 전부터 켜져 있던 iOS 서드파티 앱의 초기 TBT 송출은 앱/iOS 동작 경계상 차에서 강제할 수 없어 추가 실차 확인 필요).
- **V039 `libExSLNavi.so` 대조 기반 근접(`<=400m`) HUD 매칭 3건 교정**: 고가·지하차도 옆길(`0x51/0x52`, `0x54/0x55`) 근접 `displayType`(`0x2b/0x2c`, `0x2d/0x2e`) 좌우 반전을 순정 `SetCaseOverPass`/`SetCaseUnderPass`와 일치시키고, 터널(`0x5b`) 근접 판정이 `SetCaseUnderPass`에 가려 `0x2e`로 바뀌던 순서를 교정해 `0x5b`를 유지하도록 했으며, 같은 회전의 근접 거리가 커질 때 막대 기준 거리(`cpNearGuideDist`/`aaNearGuideDist`)를 확장해 막대가 `100%`에 고정되지 않게 고쳤습니다.

- **CarPlay INFO 동적 화면 경로**: 검토한 V039 네이티브 ABI에 한해 같은 연결에서 full/split 영역을 광고·요청하고, 해당 세대의 영상·crop 출력·실측 레이아웃이 모두 일치한 뒤 터치를 허용합니다. Surface 부모 클리핑과 전환 중 제스처 재시작을 방지합니다. 최초 동적 협상이 성립하지 않을 때만 순정 종료 완료 후 기본 모드로 한 번 복귀하며, 정상 전환을 재연결로 대체하지 않습니다. 호스트/원본 ARM/Android VM 검증과 실제 iPhone·차량 검증은 별개입니다.
- **CarPlay 자동 진입**: 실제 세션 시작 후 차량 동의·카메라·화면 off·프로필 잠금 상태를 확인해 순정 ModeManager로 한 번 진입합니다. 수동 진입/연결 종료 시 취소하며 반복 포커스 탈취를 하지 않습니다.
- **차량 측 CarPlay 최초 사용 동의**: 정확한 PhoneProjection APK/ODEX 쌍에서만 초기 팝업 타입1의 순정 ‘사용’ 버튼을 자동 실행합니다. AA/충돌/연결 해제 팝업 및 iPhone 측 승인에는 적용하지 않습니다. 비활성·숨김·사용자 선택·자동 동의 OFF는 보존합니다. 대상 앱 파일은 패치하지 않으며 build.prop wrapper는 기존 원본 복구 경로로 관리합니다.
- **시작 동의 polling**: 부팅 완료 확인 간격을5초에서1초로 줄였습니다. 부팅 자체가4초 단축되거나 모든 동의가 즉시 종료된다는 뜻은 아닙니다. 오디오 패치/포맷은 변경하지 않았고, AA 동적 화면은 별도 설계 단계입니다.

## 범용판 v0.3.102 (2026-11-29, 실차 미검증)

- **CarPlay 차선 프레임 수신 패치(0.3.102)**: V039 순정 `libiap2session.so`의 `LaneGuidanceInformation` 핸들러 표가 `0x5202`로 잘못 기록된 경우를 정확한 순정 SHA-256와 주변 구조로 확인한 뒤 `0x5204`로 교정합니다. `RouteGuidance`의 `0x5202` maneuver 경로는 변경하지 않으며, 원본은 immutable recovery manifest에 보존합니다.
- **INFO 화면 크기 관측(0.3.102)**: 패널 열기·닫기와 CarPlay 화면 진입 시 SurfaceView·창·영상 설정 폭을 함께 기록합니다. 자동 확대·축소는 미해결이며 이 항목은 진단용입니다.

## 범용판 v0.3.101 (2026-11-28, 실차 미검증)

- **CarPlay 분할 화면 터치·해상도 불일치 수정(0.3.101)**: `DipoAdapters`가 `com.daudio.app.dipo.e.a.i.mU()`를 1920으로 강제하던 훅(`screenWidth`)을 제거해 순정 분할 SurfaceView(`1280x720`)와 CarPlay 영상 스트림·터치 좌표(`0..1280`)가 일치하도록 바로잡았습니다. 전체 화면(`1920x720`)은 순정 설정("Apple CarPlay 분할 화면 사용" 끄기)에서 동작합니다.
- **카카오내비/티맵 CarPlay 회전 아이콘 누락 수정(0.3.101)**: iAP2 회전 메시지에서 `JunctionType`(항목 9)이 생략되면 순정 `HKMC_DiPO`(`e/v.java`)와 동일하게 기본값 `0`(교차로)으로 해석(`GuidanceParser`·`ClusterIcon`)해 `type=3` 직진/유도 아이콘이 `-1`(대기 화면)로 떨어지지 않도록 수정하고, `STATUS` 출처(`src`) 및 드롭(`MANEUVER_DROP`) 진단 로그를 보강했습니다.
- **`StockOwner`·AA 소켓 서버 FD 누수 수정(0.3.101)**: Android 4.3 `LocalServerSocket.accept()`가 `LocalSocketImpl.mFdCreatedInternally=false`를 남겨 `close()` 시 커널 FD를 닫지 못하는 프레임워크 결함을 회피(`StockOwner.closeAccepted`)해 약 7~9분 주기 `StockOwner exit=1` 및 `HUD owner=UNKNOWN` 이탈을 해소했습니다.
- **일시적 `UNKNOWN` 전환 시 근접 막대 게이지 보존(0.3.101)**: `CoreService.yieldToStock()`이 실제 순정 길안내(`STOCK`) 진입일 때만 `cpNearGuideDist`/`aaNearGuideDist`를 초기화하도록 바꿔, 일시적 `UNKNOWN` 직후 근접 막대 게이지가 `100`으로 되튀지 않게 했습니다.

## 범용판 v0.3.100 (2026-11-27, 실차 미검증)

- **CarPlay iAP2 차선 안내 식별(0.3.100)**: `Iap2ServerApp.odex` 패치(`route`/`bt` 모드)가 `RouteGuidanceDisplayComponent`에 차선 설명 최대 길이(항목 7=64)와 차선 저장 개수(항목 8=10)를 함께 알리고, 수정된 `RouteGuidanceItem` 클래스의 레지스터 맵을 비워 Dalvik 검증을 유지하도록 확장했습니다.
- **차선 안내 HUD 전달(0.3.100)**: iAP2 차선 정보(`0x7a`)와 `RouteGuidanceUpdate` 차선 선택 항목(16·17·18)이 회전 전환 뒤에도 미리 받은 차선 세트를 유지하며, `status=0`(비추천 `0b11`)·`1`(가능 `0b01`)·추천(`0b10`)을 순정 81바이트 `0xF1` 형식으로 변환해 계기판에 보냅니다.
- **근접 거리 게이지 수정(0.3.100)**: 유효한 미터 거리에서 `distanceErr=0`을 보내 CAN 바이트 7 하위 니블이 `0xF`로 깨지던 문제를 고치고, 순정(`CJunctionViewGuidance::GetRemainDistRatio`)처럼 근접 진입 거리(최대 400m) 기준으로 남은 거리에 비례해 줄어드는 막대(`100..10`, 원거리는 `barErr=-1, bar=0`)를 보내도록 맞췄습니다.
- **첫 CarPlay 길안내 누락 복구(0.3.100)**: iAP2 연결·식별 직후 1초 안정화 대기를 두고 `StartRouteGuidanceUpdate`를 보내며, 실제 안내 데이터(`0x78`/`0x79`/`0x7a`)가 오지 않으면 순정 내비가 활성 중이 아닐 때 제한된 백오프(2초·5초·10초·30초×3, 최대 6회)로 `Stop+Start`를 재시도하고 수신 즉시 멈추도록 고쳤습니다.
- **순정 정합·안정성(0.3.100)**: 안내 해제 시 `displayType`을 `0` 대신 순정 대기 코드 `8`로 보내고, `updateTBTSubInfo2C` 미터 단위/소수를 `(0, 0)`(km `1`)으로 맞췄으며, `StockOwner` 조회 타임아웃을 `150ms`에서 `350ms`(클라이언트 `500ms`)로 늘려 `HUD owner=UNKNOWN` 일시 이탈을 줄였습니다.

## 범용판 v0.3.99 (2026-11-27, 실차 미검증)

- **HUD 순정 상세 화면(0.3.99)**: 순정 내비 엔진(V039 `CInformation::SetSideStreetBit`)의 교차로 갈래길 규칙을 그대로 옮겼습니다. 회전 지점 400m 안에서는 순정처럼 표시 종류 13(회전)·유턴·갈림길·출구·회전교차로·고가·지하차도 코드와 갈래길(직진 0°부터 시계 방향 22.5° 칸)·회전 각도(7.5° 단위)를 보내고, 550m 밖에서는 기존 아이콘으로 돌아갑니다. CarPlay가 보내는 교차로 각도(iAP2 항목 10·11)와 Android Auto 회전교차로 출구 각도를 쓰고, 없으면 회전 종류로 순정 모양을 만듭니다.
- **진단 로그(0.3.98~0.3.99)**: 순정 내비와 우리 앱이 계기판에 실제로 보낸 값을 모두 로그에 남깁니다(`STOCK`/`OURS`).
- **안정성(0.3.99)**: 실차 로그의 StockOwner 파일 핸들 고갈·시간 초과 반복과 화면 스크립트의 stderr 오류를 고쳤습니다.
- **ETA·터널(0.3.97)**: 네이버 CarPlay가 남은 시간을 주지 않을 때 도착 예정 시각으로 채우고, 긴 터널에서 경로가 지워지지 않게 했습니다.

## 범용판 v0.3.96 (2026-11-26, 실차 미검증)

0.3.86~0.3.95 시험 빌드와 실차 로그(0.3.87, 0.3.89, 0.3.93)로 찾은 문제를 모아 고친 판입니다.

- **HUD 터널(0.3.96)**: 0.3.93 실차에서 터널에 들어가 GPS를 잃으면 회전 정보가 지워지고, 앱은 회전이 바뀔 때까지 다시 보내지 않아 HUD가 꺼진 채로 남았습니다. 0.3.94부터 위치 찾는 중 60초 동안 화면을 유지하고, 0.3.96부터는 60초가 넘어도 회전 정보를 지우지 않고 화면만 숨겨 GPS가 돌아오면 바로 다시 표시합니다. 경로 재탐색에서는 예전처럼 지웁니다.
- **로그 필터 제거(0.3.96)**: 진단, 주행 로그, USB 수집에서 개인정보 필터와 허용 목록을 없앴습니다. 지하차도 옆길이 왜 일반 화살표로 나오는지 앱이 실제로 보낸 안내 문구로 확인하기 위해서입니다. 이제 로그에 길안내 문구, 도로명, 목적지, 기기 이름, MAC 주소, Wi-Fi 이름이 그대로 남습니다. **공개 이슈에 올리기 전에 반드시 확인하세요.**
- **길안내 문구 기록(0.3.96)**: CarPlay·Android Auto에서 받은 회전 안내 문구와 도로명, 목적지를 `Gen5wNavi` 로그에 남기고, 순정 내비가 계기판에 보내는 아이콘 코드가 바뀔 때마다 주행 로그(이벤트 42)에 남깁니다.
- **HUD 순정 정합(0.3.94~0.3.95)**: 안내 종료 뒤 대기 표시 반복, 터널 PE_00 단일 소유와 재전송·해제, CarPlay·AA 차선 순서, 재시작 결과 처리 등을 순정 동작에 맞췄습니다. 근거 없이 반복 재전송하던 코드를 없앴습니다.
- **CarPlay 분할 화면(0.3.95)**: 분할 재시작을 순정과 같은 방식으로 요청하고, 동시에 두 번 재시작하지 않도록 직렬화했습니다.
- **무선 CarPlay·AA(0.3.86~0.3.92)**: iAP2 중복 연결 방지, 늦은 DipoService 바인딩 교착, 무선 오디오 포맷, BT SDP 빈 UUID, 순정 내비 계기판 표시 깜빡임 억제, StockOwner 종료 뒤 자동 재시작을 고쳤습니다.
- **주행 로그(0.3.95)**: USB에 `GEN5W-DRIVELOG`를 두면 무선·프로젝션·길안내 이벤트를 짧게 기록합니다([주행 로그](docs/drive-log.md)).
- **확인 범위**: 전체 회귀 시험, 패키지 검사, 독립 감사(P1·P2 없음)를 통과했습니다. 0.3.96 자체는 실차에서 설치하지 않았습니다. 지하차도·고가 옆길 아이콘은 아직 순정과 같다고 확인하지 못했습니다.

## 범용판 v0.3.85 (2026-11-22, 실차·실제 동글 미검증)

USB Wi-Fi 동글 드라이버를 차 커널에 맞게 다시 만들고, 무선 연결에 쓸 수 있는 동글을 5GHz 5개 계열로 넓혔습니다.

- **고침(구조체 배치)**: 이전 동글 드라이버는 차 커널에 없는 무선 확장(WEXT)을 켠 설정으로 빌드되어 커널 구조체 위치가 달랐습니다. 차에 올렸다면 엉뚱한 커널 필드를 쓸 수 있었습니다. 차 설정으로 전부 다시 빌드했고, 설정이 어긋나면 빌드가 멈춥니다.
- **고침(5GHz 핫스팟)**: 순정 핫스팟은 5GHz 149번 채널을 쓰는데, 차의 기본 규제 설정에서는 이 채널로 AP를 시작할 수 없습니다. Realtek 5GHz 드라이버가 자체 한국 채널 플랜을 쓰도록 빌드했습니다.
- **고침(모듈 누락)**: RT2870·RT3070 계열에 필수 모듈이 빠져 있었습니다. mac80211을 쓰는 모든 프로필이 이 모듈을 먼저 올립니다.
- **자동 선택(5GHz)**: RTL8812AU, RTL8812BU·8822BU, RTL8811AU·8821AU, RTL8811CU·8821CU, RTL8851BU·8831BU.
- **쓰지 않음(2.4GHz AP만 가능)**: RTL8188EU·FU·GU, RTL8192EU, AR9271 등 ath9k_htc, RT2800 계열. 꽂으면 차 화면에 이유를 알리고 드라이버를 올리지 않습니다.
- **제거**: `r8712u`, `usb8xxx`, `zd1201`은 차 커널에 없는 WEXT가 필요해 뺐습니다. `orinoco_usb`, `r8192u_usb`도 같은 이유로 빌드하지 않습니다.
- **설치 안내**: 설치가 끝나면 차 화면 알림으로 내장 Wi-Fi, USB 동글, 무선 사용 불가와 그 이유를 알려 줍니다. 전에는 USB의 결과 파일에만 남았습니다.
- **앱 화면**: 상태와 설정 화면에 Wi-Fi 방식과 동글 상태(연결됨, 꽂아 주세요, 드라이버 준비 중, 실패, 재시작 보호, 2.4GHz 전용)를 표시합니다. 무선을 쓸 수 없는 설치가 "확인 못 함"이나 "이 차는 내장 Wi-Fi"로 잘못 나오던 문제를 고쳤습니다.
- **부팅 부하**: 동글 서비스가 2초마다 드라이버 목록 전체를 다시 훑던 것을 USB 장치가 바뀔 때만 확인하도록 고쳤고, 부팅 완료 대기 간격도 10초로 늘렸습니다.
- **라이선스**: 범용판 설치 패키지의 `dongle/licenses/`에 GPL 전문과 펌웨어 고지를 함께 넣습니다.
- **빌드 경로**: 드라이버 파일에 빌드한 PC의 사용자 경로가 남지 않도록 중립 경로에서 빌드하고, 시험으로 막습니다.
- **설치 보호**: `/data` 여유 공간이 64MB 미만이면 아무것도 바꾸지 않고 설치를 멈춥니다.
- **확인 범위**: 모든 드라이버의 심볼과 구조체 배치를 차 커널과 대조했습니다. 실제 동글로 드라이버를 올리거나 AP를 켜 본 적은 없습니다. 처음에 USB CD로 인식되는 동글은 지원하지 않습니다.

## 범용판 v0.3.84 (2026-11-21, 실차·실제 동글 미검증)

설치할 때 Wi-Fi 하드웨어를 판단해, 내장 Wi-Fi가 없는 차는 USB Wi-Fi 동글로 설치합니다. 통합판에 있던 Wi-Fi 확인과 동글판을 범용판으로 옮겼습니다.

- **설치 때 Wi-Fi 판단(`wifi-backend.sh`)**: `/system`을 바꾸기 전에 한 번 판단합니다.
  - 내장 Wi-Fi(SDIO Broadcom)가 보이면 내장 방식입니다.
  - 안 보이고 Wi-Fi가 꺼져 있으면 통합판 설치기처럼 최대 8초 켜 보고 다시 끕니다. 끝내 꺼지지 않으면 아무것도 바꾸지 않고 설치를 멈춥니다.
  - 내장 Wi-Fi가 없고 지원 동글이 꽂혀 있으면 동글 방식입니다. 지원 동글은 드라이버 목록에서 준비가 끝났고(ready) AP 모드가 되는 것만입니다(지금은 ath9k_htc: AR9271·AR7010, rt2800usb: RT2870·RT3070 계열). 무선 CarPlay·Android Auto는 헤드유닛이 AP가 되어야 하기 때문입니다.
  - 둘 다 없으면 내장 방식과 똑같이 설치하고 "무선 CarPlay는 동작하지 않음"을 결과에 적습니다.
  - Wi-Fi 상태를 읽지 못하면 동글이 있어도 드라이버를 바꾸지 않습니다.
  - USB에 빈 `GEN5W-FORCE-DONGLE` 파일을 두면 확인 없이 동글 방식입니다(한 번만 적용).
  - 이미 동글 방식으로 설치된 차를 업데이트하면 확인 없이 동글 방식을 유지합니다. 이때 확인을 하면 순정 드라이버 대신 대체 모듈이 올라가기 때문입니다.
- **동글 방식의 `/system` 변경은 `/system/wifi/bcmdhd.ko` 하나뿐입니다.**
  - 순정 V039 모듈(SHA-256 `ef79d002…`)일 때만 대체 모듈로 바꿉니다. 원본은 다른 대상과 같은 불변 복구 원본으로 보관되고, 복구 USB와 부팅 보호가 되돌립니다.
  - 드라이버 모듈과 펌웨어는 `/system`에 넣지 않고 패키지 폴더(`/data`)에 둡니다.
- **동글 드라이버 서비스(`dongle.sh`)**: 동글 방식이고 자동 시작이 켜졌을 때만, 부팅이 끝난 뒤 지원 동글이 꽂혀 있으면 드라이버를 올립니다.
  - 차 커널(3.18, 사용자 공간 펌웨어 도우미 없음)은 `/lib/firmware`(이 기기에 없음)와 `firmware_class.path`에서만 펌웨어를 읽습니다. 통합판 동글판은 펌웨어를 `/system/etc/firmware`에 넣어서 실제로는 읽히지 않았을 것입니다. 이제 부팅마다 `firmware_class.path`를 패키지 펌웨어 폴더로 지정합니다. 다른 값이 이미 있으면 바꾸지 않습니다.
  - sysfs의 USB ID는 소문자, 드라이버 별칭은 대문자라서 통합판의 동글 감지는 실제 장치와 맞지 않았을 것입니다. 이제 인터페이스 modalias를 먼저 읽고, 장치 ID는 대문자로 바꿔 비교합니다.
  - 드라이버를 올리는 중에 재시작되면 다음 부팅부터 동글을 뽑았다 꽂을 때까지 멈춥니다. 실패는 연결당 3번까지만 다시 시도합니다.
- **표시와 진단**: 관리 화면의 "Wi-Fi 방식"이 실제 판단 결과(내장 Wi-Fi / USB 동글 / 확인 못 함)를 보여 줍니다. USB 결과 안내에도 적습니다. 진단 저장에 판단 결과, 동글 서비스 기록, 올라간 모듈, 펌웨어 경로, USB 장치 ID를 넣었습니다.
- **확인하지 못한 것**: 실제 동글과 실차에서는 한 번도 돌려 보지 않았습니다. 대체 모듈, 드라이버 모듈의 로드 순서, ath9k_htc AP 모드, 5 GHz CarPlay 대역은 실물 시험이 필요합니다. 코나는 내장 Wi-Fi가 있어 내장 방식으로 설치되고, 동글 코드는 쓰이지 않습니다.

## 범용판 v0.3.83 (2026-11-21, 실차 미검증)

0.3.82 실차 시험(2026-11-21 코나)에서 설치·부팅·재부팅 없음은 정상이었고, 무선 CarPlay가 연결되지 않았습니다.

- **무선 AP가 한 번도 켜지지 않던 문제를 고쳤습니다.**
  - 상시 설치(0.3.73부터)는 AP 허가 준비(`ap.sh prepare`)를 하지 않았습니다. 이 준비는 예전 실시간 덮어쓰기 설치(`boot.sh arm`)에만 있었습니다.
  - 그래서 AP 허가 표식(`/data/nemesis/gen5wkr.ap-match`)과 시스템 UID 재시작 가드 폴더가 만들어지지 않았습니다. AP 중계는 모든 요청을 "AP control not ready"로 거절했습니다(차 진단: `ap.broker.ensure`·`ap.broker.stop` 실패, Wi-Fi 꺼짐, `wlan0` 없음, WifiController에 AP 요청 기록 없음).
  - 순정 VM에 0.3.82 USB를 설치한 뒤 디스크를 직접 읽어서도 표식과 가드 폴더가 없음을 확인했습니다.
  - 이제 설치 후 훅이 `/system`을 바꾸기 전에 AP 허가를 준비합니다. 준비에 실패하면 `/system`을 바꾸지 않고 설치를 멈춥니다. 제거 때는 지금처럼 `boot.sh disable`이 표식을 지웁니다.
  - 표식 다음 단계(WPA2 설정, CarPlay용 SSID·PSK, 드라이버 로드)는 실차에서 아직 확인하지 못했습니다.
- **시동 안내(동의) 화면 닫기가 늦던 문제를 고쳤습니다.**
  - 0.3.82 차 기록: 확인 버튼이 켜지고 0.3초 뒤 닫기 요청을 보냈지만, 요청 명령은 31초 뒤에야 끝났습니다. `am broadcast`는 결과를 기다리는 순서 방송이어서, 부팅 직후 BOOT_COMPLETED 순서 방송이 끝날 때까지 백그라운드 대기열에서 기다렸습니다. 화면은 그 전에 닫혔습니다.
  - 이제 닫기 요청을 전경 대기열(`FLAG_RECEIVER_FOREGROUND`)로 보냅니다.

## 범용판 v0.3.82 (2026-11-21, 실차 미검증)

- 세션 기록이 아직 없을 때 차 화면 상태 수집기(`ui.sh`)가 15초마다 "can't open" 오류 줄을 서비스 로그에 남기던 문제를 고쳤습니다. VM 설치 시험에서 발견했습니다. 파일이 없을 때의 동작은 같고, 오류 출력만 없앴습니다(`persistent-migrate.sh`의 같은 형태도 수정).
- **v0.3.81-rc.2 VM 전체 설치 시험(순정 V039 VM):**
  - 설치에 성공했고 자동 재부팅했습니다.
  - DiPO 안에 훅 엔진이 앱 전용 경로로 올라갔습니다. bootclasspath 검사는 걸리지 않았고, 공유 dex cache는 바뀌지 않았으며, SIGBUS는 0건이었습니다.
  - 블루링크 안내 숨김 서비스와 동의 화면 서비스가 시작했습니다.
  - 재부팅 뒤 부팅이 끝나지 않았습니다. 처음에는 VM 한계로 봤지만, 블루투스 대체 서비스를 넣은 VM에서 따로 나눠 시험해 보니 **우리 코드 때문**이었습니다(아래).
- **설치 후 부팅이 끝나지 않던 문제를 고쳤습니다 (VM 2026-11-20, 실차 미검증).**
  - 설치 후 이미지에서 래퍼와 훅 엔진은 그대로 두고 우리 NEMESIS 서비스만 멈추면 509초에 부팅이 끝났습니다(순정 300~530초). 서비스를 켜면 900초가 지나도 끝나지 않았습니다. 부팅 서비스만 멈춰도, 나머지만 멈춰도 끝나지 않았으므로 여러 서비스의 부팅 중 부하가 합쳐진 문제입니다.
  - 차 화면 상태 수집기(`ui.sh`)는 이제 안드로이드 부팅이 끝날 때까지 기다리기만 합니다(10초 간격 확인).
  - 상시 설치 시작(`persistent-start.sh`)은 부팅이 끝난 뒤에 97개 대상 파일을 확인합니다. 확인이 통과해야 시작하는 것은 같습니다. 부팅 대기는 1초 간격 5분에서 5초 간격 15분으로 바꿨습니다. 느린 부팅에서 대기 시간을 넘겨 시작을 포기하던 경우도 줄어듭니다.
  - 동의 화면 타이머는 부팅이 끝난 뒤에 로그를 읽기 시작합니다. 이 장치의 logcat은 버퍼 전체를 다시 읽으므로 놓치는 줄은 없습니다. 블루링크 안내 숨김은 부팅이 끝난 뒤에 앱 파일을 확인합니다.
  - 래퍼는 앱 pid를 zygote에 바로 알립니다. 원래는 훅 엔진이 실린 느린 VM 시작이 끝난 뒤에야 알렸고, 그동안 zygote가 다른 앱 시작을 모두 멈췄습니다.
  - 고친 뒤 같은 VM에서 서비스를 모두 켜고 272초에 부팅이 끝났습니다. 부팅 뒤 97개 확인, DiPO·Core·무선 브리지 서비스 시작, 블루링크 숨김, 타이머 시작을 확인했습니다. 기능은 빼지 않았습니다.
- **부팅이 끝나고 몇 분 뒤 안드로이드가 재시작(차에서는 헤드유닛 재부팅)되던 문제를 고쳤습니다 (VM 2026-11-21, 실차 미검증).**
  - 원인 흐름은 이렇습니다.
    1. 래퍼로 띄운 앱(DiPO, 안드로이드 오토 수신 앱)은 앱마다 OEM의 클래스 미리 읽기(preload, 스레드 3개)를 처음부터 다시 했습니다.
    2. CPU가 바쁘면 그 스레드가 Dalvik GC 정지 기한을 못 지켰고, 앱이 SIGSTKFLT로 종료됐습니다.
    3. 앱을 다시 띄우는 동안 시스템(AMS)이 잠금을 쥔 채 zygote 응답을 기다렸고, 결국 watchdog이 안드로이드를 재시작했습니다.
  - 훅 엔진이 래퍼 앱 안에서만 이 미리 읽기를 건너뜁니다(`ZygoteInit.preload`). 클래스와 리소스는 처음 쓸 때 읽히는데, 이는 일반 비-zygote VM과 같은 방식입니다. 메서드가 없는 빌드에서는 순정 그대로 둡니다. VM에서 DiPO에 미리 읽기 스레드가 사라졌고, 안드로이드 오토 수신 앱의 메모리가 49MB에서 27MB로 줄었습니다.
  - 상시 설치 시작은 부팅 직후 순정 앱들이 몰려 시작하는 동안 기다립니다. 1분 부하가 CPU당 2 아래로 내려가면 시작하고, 아무리 늦어도 3분 뒤에는 시작합니다. 기다린 시간은 서비스 로그에 남깁니다.
  - DiPO 시작 요청(`am`)이 15초 안에 끝나지 못해 기능 전체가 시작되지 않던 경우를 고쳤습니다. 이제 30초까지 기다리고 최대 4번 다시 시도합니다.
  - DiPO가 이미 훅이 실린 채 돌고 있으면 시작 요청을 보내지 않습니다. 안드로이드가 부팅 때 DiPO를 이미 띄우기 때문입니다. 바쁜 DiPO에 불필요한 시작 요청을 보내면 서비스 제한 시간을 넘겨, 안드로이드가 DiPO를 종료하고 다시 띄웠습니다(VM 2회).
  - 우리 셸 서비스 6개는 낮은 CPU 우선순위(nice 10)로 돕니다. CarPlay가 쓰는 AP 중계·소유자 VM과 `am` 호출은 보통 우선순위로 되돌립니다. 래퍼 앱 자체의 우선순위는 바꾸지 않습니다. 낮추면 위의 GC 정지 기한을 더 못 지키기 때문입니다.
  - 상태 수집기는 요청이 없으면 2초마다 하던 확인을 건너뜁니다. 세션 감시는 초마다 하던 `cat`·`grep` 실행을 셸 내장 읽기로 바꿨습니다.
  - 서비스 6개를 모두 멈춘 대조 실행에서는 리셋이 없었습니다. 서비스를 켜고 수정 전 래퍼로 돌린 실행은 매번 리셋됐습니다.
  - 순정 VM에 0.3.82 USB를 새로 설치하는 시험에서 설치는 `결과: ok`였습니다. 설치 뒤 콜드 부팅은 214초(순정 156초)였고, 이후 15분 동안 리셋 0회, SIGBUS 0건이었습니다.
  - 수정 뒤 VM에서는 부팅 후 15분 넘게 리셋이 없었습니다. 그동안 DiPO 훅, Core, 무선 브리지, AP 중계가 유지됐고, 블루링크 숨김과 타이머도 확인했습니다. 1 vCPU VM은 순정 상태에서도 부하가 14~20이라 실제 차보다 훨씬 가혹합니다.

## 범용판 v0.3.81 (2026-11-20, 실차 미검증)

범용판(`gen5w.kr.portable`)만 바꾼 차량 시험판입니다. 통합판 패키지는 바뀌지 않았습니다.

### 실차 실패 원인과 수정

- **0.3.77 홈 화면 미표시 (실차 2026-11-19).**
  - 설치 후 재부팅하면 런처 등 여러 앱이 공유 dex cache를 읽다가 SIGBUS로 죽었습니다.
  - 원인은 0.3.72~0.3.77 묶음에 들어간 수정 전 훅 라이브러리입니다. 이 라이브러리가 `-Xbootclasspath/a`를 붙여 공유 캐시를 제자리에서 다시 썼습니다.
  - 0.3.78부터 막는 장치:
    - 빌드할 때 Dalvik 입력의 소스 해시(`source.sha256`)를 확인하고, `-Xbootclasspath/a` 문자열이 든 라이브러리는 거부합니다.
    - 실행 중 bootclasspath 항목 수가 바뀌면 훅이 스스로 멈추고(종료 코드 78) 표시를 남깁니다.
    - 래퍼는 실패해도 순정으로 시작합니다.
  - VM 시험에서 훅을 건 프로세스가 공유 프레임워크 jar를 열어도 bootclasspath가 그대로인지 확인합니다.
- **0.3.79 설치 거부 (실차 2026-11-20 08:03).**
  - NEMESIS에서 앱만 지운 상태여서 0.3.77의 `/system` 변경(build.prop 래퍼, odex 4개, `qb_runtime.sh`, 권한 XML, `libCarPlayAudio.so`)이 그대로 남아 있었습니다.
  - USB 설치기는 이 상태를 미리 알아보고, 아무것도 바꾸지 않은 채 "기존 설치를 업데이트하거나 삭제(순정 복구)한 뒤 다시 꽂아 달라"는 결과를 남깁니다.
  - 남은 설치를 순정으로 되돌리는 일은 설치 절차가 아니라 별도 복구 절차입니다.

### 무선 CarPlay

- **블루투스 넘김 복원.**
  - 0.3.70~0.3.78은 무선 CarPlay 중 순정 DiPO의 `onDisableBluetooth`를 막았습니다. 그래서 차 블루투스(HFP·A2DP)와 CarPlay가 동시에 연결된 채 남을 수 있었습니다. "CarPlay 통화 중" 표시나 소리 경로가 꼬이는 원인 후보입니다.
  - 이제 순정처럼 휴대폰을 CarPlay 소유로 넘깁니다. 블루투스 쪽 종료 신호로 무선 세션을 끊지 않는 처리는 그대로입니다.
- **iAP2 연결 확인 패킷 전달.**
  - 순정 Iap2ServerApp(V039)은 `Iap2Main`을 먼저 실행해 연결 확인(detect) 패킷을 보내고, 그 뒤에 `connected()`를 알립니다.
  - 중계는 `connected(5)` 이후의 서버 출력만 전달해서 이 첫 패킷을 버렸습니다.
  - 이제 우리가 무선 전환을 요청한 세션이면 바로 전달합니다. 유선이나 다른 세션의 데이터는 여전히 섞이지 않습니다.
- **iAP2 중계 진단.** 양방향 프레임 수(대기, 전달, 버림, 실패)와 `connected`·`disconnected` 순서를 기록합니다. HUD·INFO·오디오가 기대는 iAP2 링크가 어디서 멈추는지 다음 실차 로그로 확인하기 위한 것입니다.

### 통합판에서 빠졌던 기능

- 범용판으로 바꿀 때 지워진 두 패키지를 범용판 서비스로 다시 넣었습니다. 둘 다 시스템 파일은 바꾸지 않습니다.
  - **시동 안내(동의) 화면 즉시 닫기** (`timer/`): 확인 버튼이 켜지면 바로 닫습니다. 확인된 순정 SystemUI일 때만 동작합니다.
  - **블루링크 가입 안내 숨기기** (`bluelink/`): 설치할 때 원래 값을 저장하고, 제거할 때 되돌립니다.
- 두 패키지의 스크립트는 수정 없이 들어갑니다. 차 화면 앱의 두 스위치도 다시 동작합니다.
- 순정 핫스팟 스위치를 블루링크 없이 켜는 패치(`WifiSettings.odex`)는 첫 범용판부터 들어 있었습니다. 순정 odex에 적용한 결과가 시험판 `gen5w.kr.localhotspot`과 바이트 단위로 같습니다. 실차 동작은 확인하지 않았습니다.

### 시험

- WSL bash 5.3에서는 `set -e` 실패 뒤 EXIT trap이 실행되면 종료 코드가 0이 되어, 셸 시험 51개가 실패를 숨길 수 있었습니다. 모든 trap이 원래 종료 코드를 유지하게 고쳤습니다.
- 추가한 시험:
  - 남은 설치가 있을 때 설치 거부(아무것도 바꾸지 않음)
  - detect 조기 전달
  - 블루투스 넘김
  - Dalvik 입력 거부 3가지
  - 동의 화면·블루링크 스위치와 원래 값 저장

### 이전 범용판 (0.3.72~0.3.77) 요약

- 허용된 `/system` 항목을 영구 적용합니다. 부팅마다 zygote를 재시작하지 않습니다.
- `qb_runtime.sh` 부트 가드가 4번 연속 부팅에 실패하면 순정으로 되돌립니다.
- 설치 보조 프로그램 호출을 묶어 설치 시간을 줄였습니다.

## v0.3.65

- 무선 CarPlay가 연결되자마자(약 3초 뒤) 끊기던 문제를 고쳤습니다(실차 2026-11-12 19:01:59~19:02:04). DiPO의 Wi-Fi CarPlay 세션은 정상 시작됐지만(`onSessionStarted: Wireless`, `dipoActivated`), DiPO가 이때 스스로 블루투스를 끕니다(`onDisableBluetooth`). 이 때문에 2.8초 뒤 아이폰 블루투스가 끊겼습니다. 우리 브리지는 CarPlay 채널의 첫 iAP2 데이터가 와야 세션을 넘겨받은 것으로 봤는데, 데이터가 오기 전이라 이를 연결 끊김으로 보고 AP를 껐습니다. 이제 DiPO가 무선 세션을 시작하는 순간 넘겨받은 것으로 보고, 구성요소 5(CarPlay 채널 iAP2)를 바로 시작합니다. 10/26 이 차에서 동작한 빌드와 같은 시점입니다. USB로 연결된 아이폰에는 적용되지 않습니다.
- 무선 CarPlay가 아이폰의 Wi-Fi 접속까지 간 뒤 멈추던 원인을 고쳤습니다(실차 2026-11-12 17:20: 아이폰이 차 AP에 붙어 주소까지 받았지만 60초 뒤 시간초과). 차 빌드 DiPO의 iAP2 수신기(`com/daudio/app/dipo/e/g`)는 연결 번호가 1(USB)일 때만 알림을 켜고 CarPlay(AirPlay 7000번 포트)를 시작합니다. 블루투스 iAP2는 4라서 DiPO가 이후 식별·전송식별 알림을 모두 버렸고, AirPlay 서버가 열리지 않았습니다. 이전 중계 수정은 이 관문 안쪽에 있어 4일 때는 불리지도 않았습니다. 이제 수신기 입구에서 4는 1로 넘기고(중계 판단에는 USB로 치지 않음), 5는 알림만 켜고 끝냅니다. 무선 CarPlay 중의 4·5 종료와, 채널 세션(5)이 다시 보내는 식별 알림(0·24)은 DiPO에 넘기지 않습니다. DiPO 안의 무선 CarPlay 기능 판단은 꺼서 순정 한국판 경로를 씁니다. 10/26 이 차에서 무선 CarPlay가 동작한 브리지 빌드와 같은 처리입니다. DiPO 델타를 다시 만들었고(바뀐 클래스는 `e/g`, `i/e`, 우리 RelayBridge 두 개뿐), 차의 원본 DiPO ODEX로 결과 DEX를 재현해 해시를 확인했습니다.
- 차 화면 앱에서 뒤로(‹)를 누르면 앱이 강제 종료되던 문제를 고쳤습니다(실차 17:24 두 번). 차 프레임워크는 화면을 닫을 때 다음 화면 확인 과정에서 닫는 앱의 `GET_TASKS` 권한을 검사합니다(차 빌드 ActivityManagerService에서 확인). 이 권한을 선언하고, 그래도 거부되면 앱을 뒤로 보내는 방식으로 닫습니다.
- HUD가 순정 내비 안내 상태를 한 번도 읽지 못하던 문제를 고쳤습니다(차 로그 `core.owner.query` 권한 오류 263회). 상태를 읽는 system 프로세스는 Android가 띄운 앱이 아니어서, 일반 조회는 "호출자를 찾을 수 없음"으로 거부됩니다(차 빌드 코드로 확인). 셸의 `content` 명령과 같은 외부 조회 방식으로 바꿨습니다. HUD는 순정 내비가 쉬고 있다고 확인될 때만 CarPlay 안내를 보내므로(`CoreService.refreshOwnership`), 이 조회가 실패하는 동안에는 CarPlay 안내가 HUD로 한 번도 나갈 수 없었습니다. 부팅 직후 패키지 서비스가 아직 없을 때 이 프로세스가 오류로 세 번 재시작하던 것도, 준비될 때까지 기다리게 했습니다.

- HUD 보조 Android Auto 안내(`kr.gen5w.action.AA_TBT`·`gen5wkr.aa.tbt` 입력)의 계기판 출력이 실패하면 다시 보내지 않던 문제를 고쳤습니다. CarPlay처럼 1초마다 다시 보내고, 차선도 같이 다시 보냅니다. CarPlay 안내 중에는 CarPlay가 우선합니다.
- 같은 보조 안내가 종료 신호를 놓치면 마지막 화살표·도로명이 계속 남고, 음악 곡명 표시가 끝날 때 다시 나타나던 문제를 고쳤습니다. 120초 동안 갱신이 없으면 종료된 것으로 보고 지웁니다. 현재 이 보조 입력을 보내는 구성요소는 저장소에 없어, 순정 GPM 경로의 Android Auto 표시에는 영향이 없습니다.

- 무선 CarPlay가 아이폰의 첫 응답을 받자마자 끊던 문제를 고쳤습니다(실차 2026-11-12 09:15). 차의 iAP2 서버(V200710.1)는 받은 데이터를 넘겨준 뒤에도 `Iap2SvcTransportReadDone`에서 항상 false를 돌려줍니다(시스템 이미지의 Iap2ServerApp 코드와 차 로그의 버전 문자열로 확인). 이 false를 전송 실패로 보고 연결을 끊고 있었습니다. 이제는 binder 오류일 때만 실패로 봅니다. DiPO 쪽 와이파이 전환(구성요소 5) 중계에도 같은 판단이 있어 함께 고치고 DiPO 델타를 다시 만들었습니다(이전 빌드 중간 결과로 기존 델타를 바이트 단위까지 재현한 뒤 RelayBridge만 바꿈).
- 와이파이 드라이버가 켜지고 꺼지는 1.5~2초 동안 브리지의 주 스레드가 멈추던 문제를 고쳤습니다. 순정 `getWifiApConfiguration`은 와이파이 상태 머신 스레드에서 처리돼 드라이버 작업이 끝날 때까지 기다립니다. 실차 로그에서 주 스레드가 멈춘 시간이 드라이버 로드·언로드 시간과 정확히 같았고, 그동안 iAP2 단계와 아이폰 데이터 처리가 밀렸습니다. 이 조회를 백그라운드에서 합니다.
- 블루투스 SDP 응답이 순정 요청보다 늦게 오면(실차: 0.17초 늦음) 무선 중계가 순정 경로의 60초 시간초과를 다 기다리던 문제를 고쳤습니다. SDP로 CarPlay 아이폰임이 확인되고 중계가 준비돼 있으면, 순정이 프로필만 기다리는 동안에는 그 대기를 바로 끝내고 중계를 시작합니다. 순정이 이미 연결 요청까지 갔으면 끼어들지 않습니다.
- 차 안에 Android 로그를 계속 남깁니다. 차 화면 앱 패키지에 `logring` 서비스를 추가해, 무선 CarPlay·Wi-Fi·Bluetooth 동작이 담긴 Android 로그(main·system)를 `/data/nemesis/gen5wkr.logs`에 저장합니다. 2MB 파일 5개를 돌려 쓰므로 최대 10MB이고, `/data` 남은 공간이 100MB보다 적으면 저장하지 않습니다. 폴더는 root만 읽을 수 있습니다. 서비스는 준비가 끝나면 그 자신이 logcat이 되므로(exec), 멈출 때 남는 자식 프로세스가 없습니다.
- USB 진단(`diag`)은 `GEN5W-REPORT/LOGCAT-<번호>.txt`에, 차 화면 "USB에 저장"은 `gen5w-kr-diag/logcat-<번호>.txt`에 이 기록을 그대로 복사합니다. 걸러내는 줄 없이 오래된 것부터 담습니다. 그래서 무선 연결이 실패하고 시간이 지난 뒤에도 원인을 볼 수 있습니다. 이 복사가 실패해도 진단 저장은 실패로 치지 않습니다.
- NEMESIS 1.16.7은 서비스 로그(`/data/nemesis/logs/<패키지>/<서비스>.log`)의 크기를 제한하지 않습니다. 우리 패키지의 서비스 로그가 1MB를 넘으면, 같은 파일 안에서 최근 2000줄만 남기고 줄입니다. NEMESIS가 계속 이어서 씁니다. 다른 패키지의 로그는 건드리지 않습니다.
- 무선 중계가 이제 아이폰 연결 직후 바로 시작되므로, 첫 시도에서는 순정 블루투스 관리 서비스가 스스로 여는 SPP 연결을 기다립니다(실차 로그: 아이폰 연결 0.77초 뒤 순정이 SPP를 엶). 같은 연결을 두 번 요청해 충돌하지 않게 하려는 것이며, 10초 안에 오지 않으면 다음 시도(5초 뒤)에서 직접 연결을 요청합니다. 차의 블루투스는 분석한 시스템 이미지(2025년 5월)보다 새 빌드(2026년 9월)라, 이미지에서 확인한 함수가 차에 없으면 이전 방식으로 등록하도록 했습니다.
- AP 브로커 오류 기록(broker-stderr.log)이 400줄을 넘어도 나뉘지 않고 계속 커지던 문제를 고쳤습니다. 차의 mv는 -f 옵션을 받지 않아 이름 바꾸기가 늘 실패했습니다. 시험도 지금 방식(파일에 통째 저장)에 맞게 고치고, 400줄 넘으면 .1로 넘어가는지 확인합니다.
- 무선 CarPlay가 와이파이로 넘어간 뒤에는 블루투스 쪽이 끊겨도 핫스팟(AP)을 끄지 않습니다. 이전에는 아이폰 블루투스 연결 해제, SPP 끊김, 블루투스 iAP2(구성요소 4) 끊김, 블루투스 관리 서비스 재시작 중 하나만 일어나도 AP를 꺼서 이미 켜진 CarPlay 화면이 끊길 수 있었습니다. 순정 DiPO가 와이파이 CarPlay 세션을 맡은 뒤(전환 요청 수신 후)에는 DiPO의 세션 종료 신호, 유선 연결, 블루투스 끄기, 시동(전원) 켜짐, iAP2 서비스 종료, 시간 초과로만 끝납니다. 같은 이유로 그 뒤에는 PhoneProjection이 다른 기기 상태로 보여도 우리 세션을 '다른 소유자'로 보고 끊지 않습니다.
- CarPlay 실행 판정: AP 준비 + DiPO의 와이파이 iAP2(구성요소 5) 연결이 모두 되면 실행 중으로 봅니다. 이전에는 PhoneProjection의 '무선 연결됨' 상태가 와야만 실행 중으로 봤는데, 순정 시작 절차를 건너뛰는 중계 방식에서 그 상태가 보고된다는 근거가 없어 60초 뒤 실행 중인 CarPlay를 끊을 수 있었습니다. PhoneProjection 신호도 여전히 인정합니다.
- USB 진단(DIAG)에서 커널 로그와 AP 브로커 로그를 별도 파일(KERNEL-n.txt, BROKER-n.txt)에 통째로 저장합니다. 보고서는 60KB가 넘으면 나뉘고 가장 오래된 부분이 지워지는데, 직전 변경으로 넣은 큰 커널 로그 때문에 보고서 앞부분(키트 버전, 설치 상태 등)이 사라질 수 있었습니다. 순정 핫스팟 스위치 패치가 지금 적용돼 있는지(patched/original)도 보고서에 적습니다.
- 진단 보고서에 실행 중인 logcat 목록을 넣어, 전체 로그가 약 5MB만 남는 원인을 다음 보고서에서 확인할 수 있게 했습니다.
- 무선 CarPlay에서 아이폰 응답이 iAP2로 전달되지 않던 원인을 고쳤습니다. V039 시스템 이미지(2025년 5월)의 블루투스 라이브러리(com.broadcom.bt.jar)를 디컴파일해 확인한 결과(차는 더 새 빌드라 차의 라이브러리 자체는 확인하지 못했지만 차 증상과 일치합니다), 블루투스 관리 서비스가 연결되기 전에 수신 등록을 하면 라이브러리가 서비스 연결 고리를 만들기만 하고 서비스에 등록하지 않으며, 그 뒤 다시 등록해도 고치지 않습니다. 이전 버전은 서비스 연결 전(부팅 직후)에 등록해서 아이폰 데이터가 한 번도 오지 않았습니다(실차 로그: 아이폰은 132번 응답, 우리 앱 수신 0). 이제 서비스가 연결된 뒤에만 등록하고, 서비스가 재시작되면 다시 연결합니다(이전엔 재시작 뒤 다시 등록하지 못하는 결함도 있었음). 수신 등록이 안 된 상태에서는 무선 연결을 시도하지 않습니다.
- 무선 로그에 블루투스 연결 상태(BTCMStateMachine, HfDevice, A2DP, bt-btif 경고), iAP2, 핫스팟 스위치(WifiSettings, Tethering) 기록을 더하고, 순정 DiPO의 CarPlay 전환 신호를 받을 때마다 기록합니다.
- 로그 보강: 무선 중계가 조용히 멈추던 곳마다 이유를 남깁니다(블루투스 데이터 통로 연결 거부·요청 결과, iAP2 시작 거부, iAP2 상태 알림 번호와 연결/끊김, 패킷이 버려진 이유, 중계 시작을 막는 조건이 바뀔 때, 순정 조회 오류 종류). 진단에는 커널 로그 전체, 핫스팟 보조 프로그램 오류 기록 전체(차 화면 로그 저장에도 포함), 저장된 로그 파일 목록과 크기를 담습니다.
- 아이폰이 iAP2 연결 확인에 응답하지 않을 때 15초 만에 실패로 넘어갑니다. 지금까지는 핫스팟이 켜지면 이 15초 제한이 60초 대기로 덮어써져, 한 번 시도에 1분, 세 번에 약 3분을 헛되이 기다렸습니다(실차 로그로 확인). 실패 로그도 한 번 실패에 9줄씩 반복되던 것을 한 줄로 줄였습니다.
- 남은 위험을 막았습니다: 블루투스 수신 등록은 시작 즉시 한 번 하고, 블루투스 관리자 연결 알림이 오면 기존 등록을 지우고 다시 등록합니다(알림이 안 와도 동작, 중복 등록 없음). 순정 경로 생략은 중계가 실제로 준비됐고 CarPlay 아이폰으로 확인된 경우에만 합니다. 핫스팟 켜기는 1초 주기 확인 대신 블루투스 연결 직후 바로 요청합니다. 디버그 로그에 중계 단계마다 한 줄(step)을 남깁니다.
- 무선 연결을 블루투스 연결 즉시 시작합니다. 이 차에서 매번 시간초과(60초)로 끝나던 순정 경로를 기다리지 않고, 무선 중계가 준비돼 있으면 CarPlay 폰이 연결되는 순간 바로 넘어갑니다(타이머 대기 없음, 순정 경로 대기 60초는 중계가 없을 때만). 실차 로그상 폰 연결 0.06초 뒤 후보가 잡히고 핫스팟은 4초면 켜집니다.
- USB 주행 로그가 "USB 확인 안 됨(fuse-without-media-rw)"으로 멈추던 문제를 고쳤습니다. system 권한으로는 차의 USB 원본 마운트(/mnt/media_rw, 미디어 그룹 전용)를 볼 수 없었습니다. root로 실행합니다.
- 무선 CarPlay 블루투스 연결이 첫 단계에서 멈추던 원인을 고쳤습니다. 블루투스 수신 등록을 블루투스 관리자가 연결되기 전에 해서, 차에서는 등록이 무시됐습니다. 그래서 아이폰 응답이 차의 iAP2로 전달되지 않았습니다(실차 로그: 차→폰 132번, 폰→차 0번, 우리 앱에는 블루투스 알림이 한 번도 오지 않음). 이제 순정 CarPlay 앱처럼 관리자 연결 알림을 받은 뒤 등록합니다. 등록·무시된 수신도 로그에 남깁니다.
- 무선 연결 기록을 거르지 않습니다. 중계 단계가 모두 "other"로 가려져 블루투스·iAP2 연결이 어디서 멈추는지 안 보였습니다. 저장 로그를 50MB로 늘렸고(전체 40MB, 무선 전용 10MB), 기록 시작에 150MB 여유를 요구해 가득 차도 100MB 이상 남깁니다. 진단·USB 저장 시 무선 로그도 따로 복사합니다.
- 무선 CarPlay가 핫스팟을 켜다 바로 끄던 원인을 고쳤습니다. 실차 로그에서 무선 앱이 0.2초마다 핫스팟 도우미 응답을 확인하는데, 이 차의 Android 4.x는 "아직 응답 없음"을 `IOException: Try again`으로 알려 줍니다. 앱이 이를 실패로 보고 연결을 끊었고, 도우미는 연결이 끊기자 막 켜던 핫스팟을 되돌렸습니다(로그: `setWifiApEnabled` 0.19초 뒤 `Try again`, 이어서 도우미 `IOException`). 이제 이 경우는 기다림으로 처리합니다. 실패 로그에는 오류 문구도 남깁니다.
- 업데이트 속도를 개선했습니다. 실차 업데이트 17분 중 대부분은 서비스 정지 확인(한 번에 약 25초)이었고, 이 확인이 41번 반복됐습니다. 이제 마지막 전체 확인 뒤에 패키지 설치나 서비스 시작이 없었으면, 같은 관리자·모든 서비스 정지 표시·우리 앱 미실행만 짧게 다시 확인합니다. 하나라도 의심되면 전체 확인을 합니다. 전체 확인에서도 프로세스 정보를 읽을 때마다 셸을 새로 띄우던 방식을 바꿨습니다(PC 측정 약 4.6배 빠름).
- 차 화면 "USB에 저장"이 USB에 데이터를 다 쓰기 전에 "저장됨"을 표시하던 문제를 고쳤습니다. 이제 `sync`로 USB에 다 쓴 뒤 저장됨을 표시합니다. 실차에서는 파일 크기만 기록되고 내용이 없는 진단 파일과 0바이트 로그 파일이 남았습니다.
- 차에 `mknod`가 없어서, 무선 핫스팟 보조 프로그램(ApBroker)이 꺼진 이유가 기록되지 않던 문제를 고쳤습니다. 이제 오류 출력을 `gen5wkr.errors/broker-stderr.log`에 바로 쓰고(400줄을 넘으면 `.1`로 옮김), USB 진단에도 넣습니다.
- 업데이트가 "자식 프로세스가 남았다"며 다시 거절된 원인을 고쳤습니다. 시동 안내 타이머가 띄운 `logcat -s ConsentScreen`은 스크립트를 꺼도 남고, 다음 시동 안내 화면이 뜰 때까지 끝나지 않습니다. 이제 설치기는 우리 서비스 세션에 남은 `logcat`만, 같은 프로세스인지 다시 확인한 뒤 종료합니다. 다른 프로세스가 남아 있으면 예전처럼 거절하고, 남은 프로세스 이름을 로그에 적습니다.
- 업데이트·되돌리기·순정 복구·제거도 설치처럼 차 화면에 단계를 표시합니다. 첫 확인 단계(1분 정도)부터 알려 줍니다. 같은 내용을 USB의 `GEN5W-REPORT/PROGRESS.txt`에도 남겨, 중간에 USB를 뽑아도 어디까지 진행됐는지 볼 수 있습니다.
- 이미 설치된 차에서 업데이트할 때, 설치기가 서비스를 멈춘 뒤 1초만 기다리고 "자식 프로세스가 남았다"며 거절하던 문제를 고쳤습니다. 서비스 스크립트가 쉬는 동안 띄워 둔 `sleep`이 몇 초 남아 있었기 때문입니다. 이제 이런 자식이 스스로 끝날 때까지 최대 30초 기다립니다. 신호는 보내지 않고, 그 뒤에도 남아 있으면 예전처럼 거절합니다.
- 실패하면 메시지만 띄우고 끝내지 않습니다. 설치·업데이트·제거·되돌리기·순정 복구가 실패해서 서비스가 멈춘 채 남았거나 작업이 중간에 끝났다면, 설치기가 스스로 재부팅합니다. 바뀐 것이 없으면 재부팅 뒤 USB를 다시 꽂을 때 같은 작업을 다시 시도합니다. 작업이 중간에 끝났으면 다시 꽂을 때 순정 복구를 진행합니다. 같은 빌드에서 자동 재부팅은 연속 2번까지만 하고, 그다음에는 멈추고 알립니다. 진단·상태 확인은 재부팅하지 않습니다.
- USB 제거, 순정 복구, 차 화면 제거를 하면 저장된 로그 폴더도 지웁니다. 지우지 못해도 경고만 남기고 제거·복구는 계속합니다.

## v0.3.64

- v0.3.63 실차 설치 실패의 실제 원인 수정: NEMESIS는 instance 서비스(차 화면 앱 `core`)를 짧은 `am start` 셸로 켜고, 그 셸이 살아 있는 동안만 실행 중으로 보여 줍니다. core 설치 직후 이 셸이 확인 도중에 끝나서 설치기가 "서비스가 바뀌었다"며 멈췄습니다. 이제 이 셸이 끝날 때까지(최대 약 12초) 기다린 뒤 확인합니다. NEMESIS 1.16.7 소스(svc.c)로 확인했고, 같은 오류를 재현하는 시험을 추가했습니다.
- 순정 핫스팟 스위치: 차의 NEMESIS는 시스템 읽기 전용 되돌리기에 실패해도 화면 출력에 오류 번호를 남기지 않고 `nemesis.log`에만 `errno=16/16/16`(사용 중)을 남깁니다. 그래서 이유를 늘 "unknown"으로 읽고 설치를 실패 처리했습니다(11/8·11/10 실패 원인). 이제 이번 시도에서 로그에 새로 생긴 줄이 모두 16/16/16일 때만 "사용 중"으로 인정합니다. 파일 검증 통과와 rw 마운트 확인 조건은 그대로이고, 설치 끝의 재부팅에서 읽기 전용으로 돌아갑니다.

## v0.3.63

- v0.3.62 실차 설치 실패 수정: 설치 중 차 화면 앱(core)의 자동 재시작 서비스(`owner`, `uilog`)가 대기하지 않고 바로 끝나서, NEMESIS가 계속 다시 켰습니다. 설치기는 서비스가 바뀌는 것을 보고 안전을 위해 멈췄고, 같은 부팅의 자동 되돌리기도 거절됐습니다. 이제 이 두 서비스는 설치가 끝날 때까지 같은 프로세스로 기다립니다.

## v0.3.62

- NEMESIS 버전 정책: 새 설치·업데이트는 숫자로 확인된 1.16.7 미만만 거절하고, 그보다 새 버전은 상한 없이 허용합니다. 버전을 읽을 수 없으면 USB의 `GEN5W-ALLOW-UNKNOWN-NEMESIS` 확인 파일이 있어야 진행합니다. 이 파일로 숫자로 확인된 옛 버전을 우회하지는 못합니다. 복구·제거는 이 설치 하한과 상관없습니다.
- 순정 설정에서 그 휴대폰의 무선 연결이나 자동 연결을 끈 경우, 보조 무선 경로가 대신 연결하던 결함을 고쳤습니다. 이제 시작하지 않고, 진행 중이면 취소합니다.
- 부팅 직후 순정 무선 서비스 조회가 한 번 실패하면 그 Bluetooth 연결 동안 다시 시도하지 않던 결함을 고쳤습니다. 순정에 요청을 보내기 전의 조회 실패만 5·15·30초 뒤 최대 3번 다시 조회합니다.
- 중계 전환 알림은 시스템 권한을 가진 발신자만 받습니다. 중계 점검이 예외로 끝나도 대기 표시가 풀립니다.
- 유·무선 전환: 케이블을 뺄 때는 무선을 시작하지 않습니다(Apple 지침). 이전에는 연결 순서에 따라 동작이 달랐습니다. 다음 Bluetooth 연결 때 자동으로 무선을 시작합니다.
- 순정 경로로 핫스팟을 켜다 재시작되는 경우도 AP 보호(3번 연속이면 무선 끔)에 셉니다. 정상 연결이 한 번 되면 횟수를 초기화합니다.
- 제거(USB·차 화면)는 원본으로 되돌리기 전에 우리 서비스를 먼저 멈추고 확인합니다. 차 화면 제거는 USB와 같이 마지막에 완전 재부팅하며, 재부팅 뒤에도 Manager에서 앱을 지우라는 안내가 보입니다.
- 순정 복구가 중간에 멈춘 상태에서는 차 화면의 "이전 상태로 복구" 버튼을 끄고 순정 복구 USB로 안내합니다.
- 실차 미검증 시험판입니다. 차 화면 제거 뒤 재부팅 명령과 순정 경로 AP 보호는 실차에서 확인되지 않았습니다.

## v0.3.61

- 순정 핫스팟 제거 대상이 이미 원본이면 시스템 rw/ro 전환과 불필요한 helper chmod를 생략합니다. 실제 변경이 필요한 경우의 원본·체크섬·ro 검증은 유지합니다.
- 새 설치/업데이트는 확인된 NEMESIS 1.16.4–1.16.7에서만 우리 서비스 정지 API·정지 표식·자식 프로세스·Android 컴포넌트를 확인한 뒤 진행합니다. 남은 프로세스는 일괄 강제 종료하지 않고 부팅별 기록을 보존하여 재시도/원복 때도 우회되지 않게 합니다.
- 새 서비스 자동 시작은 현재 부팅의 root 소유 설치 hold·재부팅 억제 표식이 있을 때 미룹니다. 작업자가 종료돼도 미해결 세대는 시작하지 않고, 이전 부팅 표식은 복구 화면을 막지 않습니다. 복구 작업자와 제한된 진단 출력은 collector 정지와 분리합니다.
- 현재 1.16.3 차량은 먼저 수정 키트로 rollback·콜드 재부팅하고, 공식 NEMESIS를 별도로 업데이트한 뒤 설치합니다. 알 수 없는 기반 버전은 새 설치뿐 아니라 검증되지 않은 복구 우회도 거부합니다.
- private 로그 저장 실패를 경로·크기·회전·본문·최초 원인 쓰기 단계로 구분합니다. 공식 NEMESIS의 숫자 errno 3개가 모두 같은 알려진 코드일 때만 안전한 원인 분류를 보강했습니다. 실제 차량 오류 코드가 확인된 것은 아닙니다.
- 실차 미검증 시험판입니다. 기존 활성 서비스의 자식이 남으면 복구·재부팅이 필요할 수 있으며, 실제 핫스팟 변경의 ro 실패나 무선 연결 성공을 보장하지 않습니다.

## v0.3.60

- 순정형 관리 화면에 복구 상태·원인·이전 상태로 복구 버튼을 추가했습니다. 확인 후 검증된 백업만 실행하며, 기존 무결성 정보가 없는 백업은 USB rollback으로 안내합니다. 복구는 공장 초기화가 아니라 마지막 작업 직전 상태로 되돌립니다.
- USB와 앱 복구는 부팅 가드 정리와 재부팅 억제 해제가 끝나야 원복 완료 상태를 기록합니다. 정리 실패·중단 뒤 자동 원복도 복구 필요 상태와 재시도 경로를 유지합니다.
- 복구 필요 상태에서 설치·제거를 다시 시도해도 원래 실패 원인과 기능별 결과를 지우지 않습니다. 최종 정리·상태 기록 실패와 재시도 회귀 시험을 추가했습니다.
- 복구 코드 실행 전 설치된 core의 검증기, 번들·백업 무결성 영수증, 공통 잠금과 제한된 로그를 사용합니다. 실차 복구·재부팅 및 무선 연결은 미검증 시험판입니다.

## v0.3.59

- 이전 설치가 읽기 전용 재마운트 실패로 `recovery-required`에 멈춰 새 설치가 거부되던 상태를 `GEN5W-ACTION=rollback`으로 풀 수 있는지 시험으로 고정했습니다. 풀린 뒤에는 다시 설치할 수 있습니다.
- GPM 릴레이 한쪽만 예전에 만들어진 채 남은 상태에서 재설치하면 새 체크섬이 먼저 기록되어 그 파일의 정체를 잃고 원복이 거부되던 결함을 고쳤습니다. 이제 설치 전에 순정 쌍으로 되돌려 검증한 뒤 설치합니다.
- 완료 표식만 빠진 릴레이 패키지는 설치 전·후 단계 모두에서 거부하고, 복구 표식이 심볼릭 링크이면 관리 경로 밖의 파일을 건드리지 않고 거부합니다. 각각 회귀 시험을 추가했습니다.
- GPM USB 저장장치 가드(저장장치·허브만 차단하고 휴대폰은 통과)와 HUD 델타 포함. 실차 미검증입니다.

## v0.3.58

- 설치·제거·원복·부팅 복구와 무선/AP/ADB/HUD/UI의 중요 실패를 시도·단계·반환 코드·안전한 원인으로 구분합니다. 최초 실패가 원복 결과에 덮이지 않으며 수집 실패와 빈 출력도 구분합니다.
- private 오류 기록의 용량·반복 상한, 개인정보 필터와 USB 보고서 최근8회 보존을 추가했습니다. 보고서 저장 실패가 실제 작업을 중단하거나 원래 오류 코드를 바꾸지 않도록 했습니다.
- 동시 보고서 작성, 죽은 writer 잠금 회수와 실제 PID, 종료 전 broker 오류 기록, AP timeout/rejection 구분 및 핫스팟 ro 원문 무제한 캡처를 수정했습니다.
- 핫스팟 ro는 재시도 후 명시적 busy·단일 rw mount·기대 바이트 검증이 모두 맞을 때만 재부팅 필요 경고로 처리합니다. 권한/unknown/손상은 기존 실패·원복 정책을 유지합니다.
- 실차 미검증 시험판입니다. 원래 폐기된 errno를 복원하거나 Wi-Fi/SPP/자격 증명 제약을 해결한 것은 아니며, 전원·저장장치·치명적 JVM 장애 등 모든 원인의 기록을 보장하지 않습니다.

## v0.3.57

- 무선 fallback을 같은 휴대폰에서 최대 3회, 5·10초 백오프로 재시도합니다. 매 시도 순정 소유권과 세대를 다시 확인하고, component 4 pipe 소유권 정리 및 종료 시 AP 정리 누락을 수정했습니다.
- 화면 요청의 최신 순서·부팅 ID·30초 만료를 검증하고, 오래된 상태에서 조작을 차단합니다. 제거 요청은 배타적으로 처리합니다.
- ADB 설정과 실제 daemon/listener 상태 및 요청 결과를 구분하며, 같은 ON 요청으로 고장난 daemon을 복구합니다.
- HUD 소유권 heartbeat와 제한된 provider 관찰, AA 소켓 재시도/종료 정리를 추가했습니다. 준비 상태를 실제 연결 성공으로 표시하지 않습니다.
- 실차 미검증 시험판입니다. Wi-Fi 드라이버/wlan0·순정 자격 증명·실제 CarPlay/HUD 출력은 보장하지 않으며 CarPlay의 ADB AP 우선권 정책은 유지합니다.

## v0.3.56

- 차 안 화면을 순정 설정의 메뉴·탭·버튼 리소스와 197dp 메뉴/60dp 제목 줄/26·22sp 글자 기준으로 정리했습니다. 시계·날짜는 실제 SystemUI에 맡겨 앱 내부 중복 표시를 제거했습니다. 설치된 OEM 그림만 읽으며 제조사 APK·글꼴을 배포하지 않습니다.
- 켜기/끄기는 순정 핫스팟 항목을 추적하여 왼쪽 시스템 체크박스로 바꿨습니다. 실제 순정 핫스팟과 다른 빨간 ON/OFF SlideSwitch를 선택했던 구현을 정정했습니다. 차량의 기본 체크박스 테마를 사용하며 행 전체 터치, 잠금·미확인 차단과 체크 상태 접근성을 유지합니다.
- 실제 앱 UI instrumentation으로 체크박스 상태·배치·설정 요청·잠금·작은 화면·언어·제거 취소를 확인했습니다. 에뮬레이터의 기본 체크 그림과 차량 테마는 다르며 실차 외관·핫스팟·CarPlay 성공은 아직 미검증입니다. 이번 버전은 UI 보완으로 무선 연결 성공을 보장하지 않습니다.

## v0.3.55

- V039 순정 핫스팟 로컬 스위치를 선택 설치 모듈로 포함했습니다. USB 루트의 `GEN5W-LOCAL-HOTSPOT` 표식으로 켜며, 블루링크 가입·인터넷 서비스는 활성화하지 않습니다. APK/ODEX 정본이 일치할 때만 적용합니다.
- 핫스팟 모듈을 통합 제거·복구 스냅샷·부팅 복구·앱 제거에 등록했습니다. `/data` 초기화 뒤에도 원본·복구 도구를 `/system`에 보존합니다.
- 설치 뒤 read-only remount 실패 시 원본을 복원하고 실패로 보고합니다. 죽은 프로세스의 잠금과 중단된 임시 파일 때문에 제거까지 막히던 경로를 복구하고, 임시 파일은 백업에 보존합니다. 빌드는 매번 새 staging에서 생성합니다.
- CarPlay가 일반 ADB용 핫스팟을 끄는 순정 소유권 정책과 AP 부팅 복원은 변경하지 않습니다. 실차 스위치·Wi-Fi·CarPlay 성공 여부는 아직 미검증입니다.

## v0.3.54

- 무선 CarPlay: 휴대폰이 우리 AP에 붙어야 CarPlay 채널(구성요소 5)이 생기므로, 연결용 Wi-Fi(AP)를 구성요소 5를 기다리지 않고 블루투스 SPP·자격 증명이 준비되는 즉시 시작하도록 순서를 바꿨습니다(`BtRelaySession`). AP를 요청한 뒤에는 핸드오버 제한시간을 새로 늘리지 않습니다. 단위 테스트를 추가했습니다. 실제 차에서의 동작은 아직 확인하지 못했습니다.
- 차 안 화면을 차 순정 "일반 설정" 화면 모양에 맞춰 다시 만들었습니다: 위쪽 바와 가운데 제목 줄, 왼쪽 정렬 메뉴(선택 항목은 하늘색 글자와 띠), 줄이 꽉 찬 목록과 구분선, 오른쪽 설명 칸(화면이 넓을 때만). 바탕은 순정 화면 사진에서 확인한 대로 위는 검정, 아래에서 현대 블루가 올라오는 그라데이션입니다. 색은 현대 공식 9색만 씁니다(투명도·섞은 회색 없음).
- 순정 Settings 앱의 그림 자원(`co_btn_bg_list_sel`, `co_btn_bg_tab_sel`, `set_bg_submenu` 등)을 분석해, 선택한 메뉴·탭이 아래에서 올라오는 빛과 하단의 밝은 선으로 보이게 했고(이후 단색으로 바꿈), 왼쪽 메뉴 칸은 내용 칸보다 어둡게, 버튼은 눌렀을 때 색이 바뀌게 했습니다. 순정의 ON/OFF 글자 스위치 모양은 사진에서 확인하지 못해 기존 스위치를 유지했습니다.
- 위쪽 바와 제목 줄은 순정 사진을 다시 보니 볼록하지 않고 평평했으므로 평평하게 두고, 순정처럼 바 가운데에 시계와 날짜를 넣었습니다. 중간중간 들어가던 그라데이션(선택 항목의 빛, 상단 바)은 없애고 단색으로 했고, 전체 바탕은 위쪽 3분의 2가 검정이고 아래쪽 3분의 1에서만 현대 블루가 올라오는 그라데이션입니다(목록 칸은 투명하게 두어 바탕이 비칩니다). 선택한 메뉴·탭은 순정 근접 사진을 픽셀로 재서, 거의 검정 바탕에 아래쪽만 아주 옅은 남색 빛이 돌고 가는 선이 있는 모양으로 했습니다(현대 블루·스카이 블루를 낮은 불투명도로 사용). 선택되지 않은 글자는 모두 흰색입니다.
- 기록 화면의 위쪽 필터 두 줄을 글자 탭(밑줄) 한 줄과 "출처" 순환 버튼 하나로 바꿨습니다.
- 관리 화면 등이 몇 초마다 깜빡이던 것을 줄였습니다. 화면을 다시 그릴 때 스크롤 위치를 첫 프레임 전에 복원합니다(이전에는 한 프레임 맨 위로 갔다가 되돌렸음). 차에서의 확인은 아직입니다.
- 진단에 "차 Wi-Fi" 상태(`wlan0` 있음/없음)를 넣었고 정보 화면에 줄을 추가했습니다. 지난 진단에서 차의 Wi-Fi 칩이 올라오지 않았기 때문입니다.
- 진단의 logcat 수집에 핫스팟·블루링크·텔레매틱스·가입 확인·토스트 줄을 추가했고, 텔레매틱스 `prov_info`/`service_info`의 가입·상태 관련 필드(값 이름이 일치하는 것만)를 읽기 전용으로 담습니다. 동작을 바꾸지는 않습니다.
- 사용하지 않는 `Widgets.Icon`·`Widgets.Dot`을 지웠습니다.

## v0.3.53

- 차 안 "기록" 화면이 비던 문제의 유력한 원인을 고쳤습니다. 수집기가 줄 수를 세는 변수 이름으로 `LINES`를 썼는데, mksh에서 `LINES`는 터미널 크기를 담는 특수 변수라 값이 마음대로 바뀝니다. 환경의 값이 한도(200)보다 크면 기록을 한 줄도 쓰지 않습니다. 이름을 바꾸고, 환경에 `LINES=999`가 있어도 기록이 모이는지 보는 테스트를 넣었습니다(옛 코드에서는 이 테스트가 실패함을 확인). 차의 셸에서 실제 값이 얼마였는지는 확인하지 못했으므로 이것이 차에서 비던 원인이라는 것은 아직 추정입니다.
- 진단의 logcat 수집에서 1초마다 찍히는 잡음 줄(`[TEST]`, `ModeManagerService`, `getTopPackageName`, 연결 없음 반복 줄)을 빼고 블루투스·카플레이 연결 줄을 넣었습니다. 비던 `ifconfig`는 인터페이스별(wlan0, ap0, p2p0)로 읽습니다. 마운트 표, `/mnt`·`/storage` 폴더, USB 루트 목록(이름만)을 진단에 추가했습니다. USB 주행 기록이 쓰지 못하는 이유(`fuse-without-media-rw`)를 확인하기 위한 것입니다.
- Wi-Fi ADB 스위치 설명을 바로잡았습니다. 이 스위치는 차의 Wi-Fi를 켜지 않고 접속 포트만 엽니다. 차가 이미 Wi-Fi에 연결돼 있어야 접속됩니다.
- 알려진 문제(미수정): USB 주행 기록(`drive-log`)은 이 차의 USB가 FUSE(`/storage/usb0`)로 보이는데 `/mnt/media_rw/usb0` 폴더가 없어서 "검증 못 함"으로 판단해 쓰지 않습니다. 검사를 풀기 전에 이 차의 마운트 구조를 확인합니다.

## v0.3.52

- USB에 저장하는 진단 파일에 `===== deep` 구역을 추가했습니다. 차를 한 번 더 가지 않고 무선이 안 되는 원인을 바로 볼 수 있게 하는 읽기 전용 수집입니다(화면에는 나오지 않고, 개인정보 필터를 거치며 부분마다 줄 수가 제한됩니다): 부팅 시각과 시계, 기록 화면 수집기 자체 점검(기록 폴더와 파일 크기, 화면 파일 크기), `gen5wkr.*` 표식 파일 내용, 모든 패키지 로그의 끝 120줄, 무선 설치 로그 150줄, `nemesis.log` 중 gen5w·재부팅·오류 줄, 무선 호스트 앱 폴더와 파일, `dumpsys`로 본 호스트 서비스 상태와 패키지 정보, 투영·Wi-Fi 관련 패키지, 관련 프로세스, Wi-Fi·투영·부팅 속성, `ifconfig`·`netcfg`, Wi-Fi 데이터 폴더 이름(내용은 읽지 않음), 커널 메시지 중 Wi-Fi 관련 100줄, 차량 기능 파일(build.prop, featurexml, 권한 XML) 줄, logcat 중 앱 충돌·호스트·Wi-Fi·카플레이 관련 450줄.
- 저장에 시간이 더 걸립니다(화면은 최대 40초 "저장하는 중"으로 표시). 무선 연결을 고치는 변경은 아닙니다. 원인은 이 진단 파일로 확인합니다.

## v0.3.51

- 차에서 "기록" 화면이 비어 있고 USB 진단 파일의 기록 칸도 비어 있던 문제를 고쳤습니다. 수집기가 패키지별 `logs` 폴더만 읽었는데, 이 차에서는 무선 설치 로그가 `/data/nemesis/gen5w.kr.wireless.log`에 있고 서비스 출력(`WAIT bridge: ...`)은 `/data/nemesis/nemesis.log`에 쌓였습니다. 이제 두 파일에서 gen5w 관련 줄만 개인정보 필터를 거쳐 읽습니다(`wireless`, `nemesis` 태그).
- 진단 파일에 읽기 전용 Wi-Fi 정보를 추가했습니다: 관련 속성, 네트워크 인터페이스 목록과 상태(wlan0/ap0/p2p0), hostapd·wpa_supplicant·dnsmasq·호스트 프로세스 유무. 휴대폰에 차 Wi-Fi가 안 보이는 원인을 좁히기 위한 것이며 원인을 고치는 변경은 아닙니다. 사실 줄 수 한도를 60에서 110으로 늘렸습니다.
- 이 변경으로 무선 연결이 되는 것은 아닙니다. 아직 원인은 확인하지 못했습니다.

## v0.3.50

- 차 안 화면의 모든 색을 현대자동차 공식 색 9개(hyundai.com CI 전용색상 페이지)로만 바꿨습니다: Hyundai Blue `#002C5F`, Sand `#E4DCD3`, Light Sand `#F6F3F2`, Gold `#A36B4F`, 흰색, 검정, Active Blue `#00AAD2`, Sky Blue `#AACAE6`, Active Red `#E63312`. 이전 버전의 임의 색(남색 도는 검정 배경과 패널, 초록, 노랑 등)은 모두 없앴습니다. 배경은 검정, 패널과 위쪽 바는 Hyundai Blue, 강조와 "정상" 표시는 Active Blue, 주의는 Gold, 오류와 제거는 Active Red, 보조 글자는 Sky Blue입니다.
- 테스트(`PaletteTest`)가 화면 소스의 색 값이 위 9개(와 투명)뿐인지 검사합니다. 사용할 수 없는 상태의 스위치만 흐리게(불투명도) 그립니다.
- 공식 팔레트에는 초록과 노랑이 없어서 "정상"은 Active Blue로, "주의"는 Gold로 보입니다. 순정 Gen5W 화면과 같다고 보장하지 않습니다.

## v0.3.49

- 차 안 화면 디자인을 다시 만들었습니다. 글자 줄만 있던 화면을 둥근 패널로 묶고, 켜기/끄기는 실제 토글 스위치로 바꿨으며 행 전체를 눌러도 바뀝니다(터치 영역 확대). 정보 화면 맨 위에 큰 상태 카드(무선 사용 가능 / 무선 대기 중과 원인)를 두었고, 상태 값은 색 알약으로 보입니다. 옆 메뉴에는 아이콘을 그려 넣고 선택 항목을 둥근 강조로 표시합니다. 기록은 출처 태그가 붙은 목록이고 오류는 빨간 태그와 굵은 글자로 보입니다. 알림 상자에는 왼쪽에 색 띠를 넣었고, 제거 버튼은 빨간색으로 구분했습니다.
- 아이콘과 토글은 이미지 파일 없이 코드로 그립니다(`Widgets.java`). 색과 글꼴 규칙은 v0.3.48과 같습니다(현대자동차 공식 CI 색 기반, 시스템 글꼴).
- 동작과 파일 구조는 바꾸지 않았습니다. 에뮬레이터(1024x600)에서 정보, 켜기/끄기, 기록, 관리, 제거 경고를 확인했고 차 화면에서는 아직 확인하지 못했습니다.

## v0.3.48

- 차 안 화면을 한국어 기본으로 바꾸고 오른쪽 위에 한국어/영어 전환 버튼을 넣었습니다. 고른 언어는 앱 폴더의 `lang-en` 파일 유무로 기억합니다. 영어일 때는 기록 줄을 번역하지 않고 원문 그대로 보여 줍니다. 모든 화면 문장에 영어가 있는지는 테스트(`I18nTest`)가 소스에서 직접 검사합니다.
- 메뉴 이름을 `정보 / 켜기/끄기 / 기록 / 관리`로 바꾸고 옆 메뉴 글자를 15sp에서 20sp로, 메뉴 높이를 56dp에서 68dp로 키웠습니다.
- 색을 현대자동차 공식 브랜드 색(hyundai.com CI 페이지)에 맞췄습니다: 위쪽 바 Hyundai Blue `#002C5F`, 강조 Active Blue `#00AAD2`, 글자 Light Sand `#F6F3F2`, 오류 Active Red `#E63312`. 어두운 배경은 공식 팔레트에 없어 남색 도는 검정으로 직접 정했고, 초록과 노랑은 상태 표시용 색입니다. Gen5W 인포의 실제 UI 규격은 공개되어 있지 않아 차 화면과 같다고 말할 수 없습니다.
- 코드 리뷰에서 나온 문제를 고쳤습니다:
  - Wi-Fi ADB를 켠 뒤 재부팅하면 앱 폴더에 남은 요청 파일 때문에 다시 켜지던 문제: ADB는 이제 "새 번호가 올 때 한 번만" 적용하고, 마지막으로 적용한 번호는 root 폴더(`gen5wkr.ui-adb`)에 둡니다.
  - 제거 도중 시동이 꺼지거나 서비스가 다시 시작되면 잠금과 "제거하는 중" 상태가 남아 다시 제거할 수 없던 문제: 서비스가 시작할 때 낡은 잠금을 지우고 "실패(interrupted)"로 표시합니다. 잠금은 동시에 두 번 만들어지지 않게 한 번에 만듭니다. 제거 중에는 스위치 표식을 다시 만들지 않습니다.
  - 진단 저장이 메인 수집 루프와 같은 임시 파일 이름을 써서 서로 지우던 문제: 저장은 자기 이름(`*-save.tmp`)을 씁니다.
  - 무선 호스트가 반복 실패해 멈출 때 진단 줄 40개가 설명 줄 뒤에 붙어 화면이 "원인을 확인하지 못했습니다"만 보이던 문제: 진단 줄을 먼저 쓰고 설명 줄을 마지막에 씁니다.
  - 스위치를 연달아 누를 때 요청 파일 쓰기가 겹쳐 앞선 표시가 되돌아가던 문제: 쓰기를 한 줄로 세우고 가장 새 요청만 실패 처리합니다.
  - 5초마다 화면을 다시 그려 스크롤이 맨 위로 돌아가던 문제: 같은 탭에 있으면 스크롤 위치를 유지합니다.
  - 저장과 제거 요청 번호를 시계가 아닌 무작위 숫자로 바꿨습니다(차 시계가 맞지 않거나 재부팅 뒤 같은 값이 나올 수 있어서).
  - "화면에서 무선을 꺼 두었습니다" 줄이 번역되지 않던 것을 고쳤습니다.
- 알고 있지만 고치지 않은 것: 차 안 제거는 USB 제거 키트의 트랜잭션과 롤백이 없고, 중간에 실패하면 그 단계에서 멈춰 일부만 제거된 상태로 남습니다(강제로 지우지 않음). 패키지의 제거 훅은 직접 한 번, NEMESIS가 한 번 더 실행합니다. 무선 호스트가 만드는 준비 파일을 root가 읽는 부분에는 시간 제한이 없습니다. 무선 감독이 5초마다 릴레이 파일 해시를 다시 확인하는 부분(이 버전 이전부터 있던 동작)은 무선 동작에 걸려 있어 차 시험 전에는 건드리지 않았습니다.

## v0.3.47

- 차 안 화면에 ONOFF와 관리를 만들었습니다. ONOFF에서 무선 CarPlay/Android Auto, 시동 안내창 자동 닫기, 블루링크 월간 안내 숨기기, CarPlay HUD를 켜고 끌 수 있습니다. 끄는 것은 제거가 아니며 설치된 파일은 그대로 남아 언제든 다시 켤 수 있습니다. 오디오·주행 기록·Wi-Fi 동글은 설치 방식으로 정해져 화면에서는 바꿀 수 없다고 표시합니다.
- 스위치 동작: 화면은 자기 앱 폴더에 요청 파일(`ui-request`)만 쓰고, root 수집 서비스가 정해진 단어(`wireless|timer|bluelink = on|off`)만 읽어 root 소유 폴더의 표식 파일을 만들거나 지웁니다. 각 패키지 서비스가 그 표식을 봅니다. root는 앱 폴더에 쓰지 않습니다. 설치기의 유선 전용 표식(`gen5wkr.wireless-disabled`)과 재시작 보호 표식은 건드리지 않으며, 둘 중 하나가 있으면 무선 스위치는 잠겨 있다고 표시합니다.
- 무선 감독은 화면에서 끈 표식이 있으면 무선 호스트를 띄우지 않고 "화면에서 꺼짐"을 로그에 남깁니다. 안내창 타이머는 표식이 있으면 닫기 요청을 보내지 않아 순정 10초 타이머가 그대로 동작합니다. 블루링크는 표식이 있으면 설치 때 저장한 원래 값을 한 번 되돌리고 다시 숨기지 않습니다. HUD는 앱 폴더의 표식 하나이며 끄면 서비스가 시작하지 않고 끝납니다.
- 요청 파일은 앱이 바꿔치기할 수 있으므로 256바이트 초과는 무시하고, 읽기는 별도 프로세스에서 3초 안에 끝나지 않으면 멈춥니다(파이프로 바꿔 root 서비스를 멈추게 하는 것을 막기 위해).
- 관리 화면에 진단 저장 버튼을 넣었습니다. 누르면 상태, 최근 기록, 이 차의 시스템 정보(ADB 관련 속성, 업데이트 관련 패키지 이름, `/data/nemesis` 권한, USB 마운트)를 한 파일로 USB의 `gen5w-kr-diag/diag-<번호>.txt`에 저장하고, 차 안에도 한 부 남깁니다. USB가 마운트되어 있지 않으면 "USB 없음"으로 표시하고 USB 폴더에 쓰지 않습니다. 개인정보가 들어 있을 수 있는 줄은 뺍니다.
- ONOFF에 Wi-Fi ADB 스위치를 넣었습니다(이번 부팅만). 켜면 런타임 속성 `service.adb.tcp.port`만 5555로 바꾸고 adbd를 한 번 다시 시작합니다. 영구 속성은 건드리지 않아 차를 껐다 켜면 꺼집니다. 순정 ADB 키 승인(`ro.adb.secure=1`)은 그대로 필요합니다. 상태가 바뀔 때만 adbd를 다시 시작합니다.
- 이 차에 대한 읽기 전용 정보를 수집합니다(한 번 시작할 때). 다음 버전에서 OTA 차단과 차 안 제거를 만들 때 필요한 이름과 권한을 이 파일로 확인합니다.
- 관리 화면에서 차 안 제거를 할 수 있습니다(두 번 확인). NEMESIS 공식 문서의 `nemesis uninstall <package-id>`를 USB 제거 키트와 같은 방식으로 씁니다. 패키지마다 먼저 자기 `preuninstall` 훅을 실행해 성공해야 하고(NEMESIS 1.15는 훅 실패를 무시하므로), 그다음에 NEMESIS가 제거합니다. 순서는 주행 기록, 블루링크, 안내창, 무선 감독, 오디오, 무선, 동글입니다. 처음 실패에서 멈추고 `--force`는 쓰지 않으며, 실패한 패키지와 이후 패키지는 그대로 남습니다. 코어 앱(이 화면과 수집 서비스가 들어 있음)은 스스로 지울 수 없어 마지막에 NEMESIS Manager의 My Packages에서 지웁니다. 제거가 끝나면 USB 키트와 같은 표식(`gen5wkr.wireless-disabled`, `ap-match`, `ap-hotspot-feature`)과 화면 스위치 표식을 지웁니다.
- 진단 저장은 요청 읽기의 3초 제한에 걸리지 않도록 백그라운드로 실행합니다.
- 글자와 터치 영역을 키웠습니다(본문 18sp, 스위치 높이 84dp 이상). 실제 차 화면에서의 크기는 확인 전입니다.

## v0.3.46

- 차 안 화면을 추가했습니다(읽기 전용). 코어 앱의 `Gen5W KR` 화면에서 INFO(무선 호스트·릴레이·재시작 보호·설치 버전, 대기 중이면 이유 한 줄)와 LOG(모든 Gen5W KR 패키지의 최근 기록)를 한국어로 봅니다. ONOFF와 관리(제거)는 안내만 보이고 다음 버전에서 만듭니다. 자세한 내용과 차에서 확인할 것은 `docs/in-car-ui.md`에 있습니다.
- 코어 패키지에 `uilog` 서비스(root)를 추가했습니다. 모든 `gen5w.kr.*` 패키지의 서비스 로그와 gen5w logcat을 15초마다 모아 `/data/nemesis/gen5wkr.ui`에 씁니다. 용량 상한을 두었습니다(원본 128KB 초과는 건너뜀, 패키지당 25줄, 전체 200줄, 한 줄 200자). MAC·SSID·비밀번호·일련번호·VIN이 든 줄은 버립니다. 앱이 소유한 폴더에는 쓰지 않습니다.
- 로그 파일과 진단 파일의 원문은 영어 코드 그대로이고, 화면에서만 한국어로 번역합니다.

## v0.3.45

- 무선 호스트 앱이 릴레이를 켜는 순간 죽던 원인으로 보이는 문제를 고쳤습니다. 릴레이는 순정 Broadcom BTCM(`com.broadcom.bt`)과 Telechips iAP2(`com.tcc.iap2`) 클래스를 직접 부르는데, 호스트 앱 매니페스트가 이 시스템 라이브러리를 요청(`uses-library`)하지 않아 앱 클래스로더에 올라오지 않았습니다. 두 라이브러리를 요청합니다.
- 릴레이를 켜다가 시스템 클래스를 찾지 못하면 프로세스가 죽는 대신 `gen5w-wireless: relay start failure: <예외 이름>`을 남기고 끝납니다. 감독 프로세스가 호스트 실패 때 모으는 시스템 로그에 이 줄이 포함되도록 필터를 넓혔습니다.

## v0.3.44

- USB 진단(`GEN5W-ACTION=diag`)에 브리지 런타임 상태를 추가했습니다. 설치기와 감독 프로세스의 표식 파일(`gen5wkr.*`), 재시작 보호 횟수, 무선 호스트 앱의 존재와 준비 파일, DiPO·iAP2 파일의 MD5와 기록된 해시를 함께 저장합니다. 진단 스크립트는 USB에서 실행되므로 재설치 없이 바로 쓸 수 있습니다.
- 브리지 감독 프로세스가 조용히 끝나거나 대기하는 이유를 `bridge.log`에 남깁니다. 시작하지 못한 이유(`FAIL bridge: …`), 대기 사유(`WAIT bridge: …`: 재부팅 대기, match 모드 아님, 재시작 보호 꺼짐, 동글 인터페이스 없음)를 바뀔 때마다 한 줄씩 기록합니다.
- 무선 호스트가 반복해서 시작하지 못하면 그 직전의 시스템 로그(`kr.gen5w`, `AndroidRuntime`, `ActivityManager`) 최근 40줄을 `bridge.log`에 함께 남깁니다.

## v0.3.43

- 차에서 V039 릴레이 설치(`lpatch` 조립, `dexopt` 사전 최적화, 파일 교체)가 처음으로 성공했습니다. 그 뒤 `core`의 설치 전 검사가 route 전용 패치만 인식해 릴레이가 남기는 Bluetooth 세션 패치를 "일치하는 브리지 없음"으로 판정하고 전체를 원복하던 문제를 고쳤습니다. 이제 두 패치 모두 경로 기능이 있는 브리지로 인식합니다.
- 점검 도구도 Bluetooth 세션 패치를 알 수 없는 상태(`unknown`)가 아니라 경로 기능 패치 상태로 분류합니다.

## v0.3.42

- V039 릴레이 설치가 차에서 세 번 연속 실패한 원인을 고쳤습니다. NEMESIS는 패키지의 네이티브 파일을 실행 권한 없이(0644) 풀어 두는데, 설치 스크립트가 실행 권한을 주는 목록에 `lpatch`가 빠져 있어 릴레이 APK 조립 직전에 "lpatch is missing or not executable"로 멈췄습니다.
- 테스트의 모의 `lpatch`를 패키지 안의 0644 파일로 바꿔, 실제 설치와 같은 조건에서 실행 권한 부여를 검증합니다. 수정 전 코드로는 이 테스트가 실패합니다.

## v0.3.41

- 릴레이 APK 조립이 실패하면 `lpatch`의 출력(원본 파일 해시 불일치 등)과 조립에 쓴 순정 DiPO ODEX·APK의 MD5를 `GEN5W-REPORT/EXEC_LOG.txt`에 남깁니다. 차 V039에서 v0.3.40이 `lpatch` 조립 단계에서 실패한 원인을 확인하기 위한 것입니다.

## v0.3.40

- V039 릴레이 설치에서 `dexopt --preopt` 호출을 고쳤습니다. 기기 환경에 없던 부트클래스패스(`BOOTCLASSPATH`)를 기기의 `/init.environ.rc` 값, 없으면 V039 기본 목록으로 지정하고, 출력 파일을 미리 만들지 않고 `dexopt`가 새로 쓴 결과를 순정 속성의 파일에 옮깁니다.
- 브리지 설치가 실패하면 어느 단계에서 왜 실패했는지 `GEN5W-REPORT/EXEC_LOG.txt`에 남깁니다. 조립(`lpatch`), 스테이징, `dexopt` 종료 코드와 출력, 파일 교체, 최종 해시 확인이 각각 구분됩니다.
- 설치기가 훅 실패 때 종료 코드를, NEMESIS 설치 실패 때 패키지 등록 여부를 함께 보고합니다.
- 전체 테스트를 병렬로 실행해 1분 20초 안팎으로 줄였습니다. Git Bash에 `mksh`가 없으면 셸 테스트를 WSL로 자동 전환합니다.

## v0.3.39

- 남은 시간(`TimeRemaingToDestination`)을 초 단위로 읽어 도착 시각을 클러스터 `updateTBTSubInfo`로 전달합니다.
- USB 드라이브 로그에 도착 예정·남은 시간·남은 거리 원시값(이벤트 33, 35)과 안내 문구의 요금 금액(이벤트 34)을 기록합니다.
- USB 로거가 이벤트 23·28·29·32를 허용 목록에서 빼 기록하지 않던 문제를 고쳤습니다.

## v0.3.38

- 목적지까지 남은 거리(CarPlay `DistanceRemaing`)를 클러스터 `updateTBTSubInfo`로 전달합니다. 재탐색·종료·연결 해제 때 지웁니다.
- 목적지 이름(`DestinationName`)을 순정 DiPO와 같은 방식으로 `updateTPFlexibleDestinationName`에 전달합니다.

## v0.3.37

- V039 릴레이의 DiPO 수정판을 PC에서 만든 APK 대신 **헤드유닛이 자기 순정 파일에서 만드는 델타 패치**로 전환했습니다. 패키지에는 제조사 APK가 없고 `HKMC_DiPO.relay.lpd`와 `lpatch`만 들어갑니다. 순정 ODEX의 해시와 결과 `classes.dex`의 해시가 모두 맞을 때만 만들며, 순정 APK는 기존 SHA-256 검사를 통과해야 합니다. 이제 기본 빌드에 포함됩니다.
- 릴레이가 동작하는 중에 다른 순정 투영 소유자가 나타나면 릴레이를 취소합니다. 읽기에 실패한 경우에는 취소하지 않습니다.
- 릴리스 감사가 릴레이 페이로드의 완전성(델타·마커·해시 목록)과 제조사 파생 APK의 부재를 확인합니다.
- 실차 CarPlay 연결, 통화·오디오·HUD·재연결은 아직 검증하지 않았으므로 설치 중단 안내를 유지합니다.

## v0.3.36

- V039 순정 PhoneProjection이 `isPossibleWCP=false`로 중단될 때만 실행되는 무선 CarPlay 보조 경로를 완성했습니다. 순정 Broadcom SPP, iAP2 component 4·5, DiPO 내부 CarPlay 채널, 프로젝션 AP를 한 세대의 상태 기계가 순서대로 소유하며 유선 연결·Android Auto·순정 연결이 있으면 즉시 정리합니다. 순정 프로필 생성에 실패해 유형이 없는 경우에는 오래된 UUID 캐시를 쓰지 않고 새 SDP 결과에 Apple CAFE/CAFF 서비스가 있는 기기만 보조 경로로 보냅니다.
- 제조사 파일은 저장소와 공개 릴리스에 넣지 않습니다. 사용자가 보유한 정확한 V039 DiPO APK·ODEX에서 로컬 시험용 APK를 재현하는 해시 고정 빌더와 비공개 staging 절차를 추가했습니다. 완성 마커와 모든 파일 해시가 맞지 않으면 보조 경로는 시작되지 않습니다.
- V039 시험 경로는 DiPO APK·ODEX와 Iap2ServerApp ODEX 원본을 함께 백업하고, DiPO APK를 preopt한 뒤 쌍으로 적용합니다. 설치·최적화 실패와 제거 때 원본을 복원하며, 부트가드도 APK·ODEX 쌍을 함께 검사합니다. APK와 ODEX의 원자적 rename 사이에 전원이 끊겨 한쪽만 적용된 경우도 기록된 릴레이 해시와 순정 원본 검증을 통과해야만 두 파일을 함께 복원합니다.
- component 5 요청을 알리기 전에 대기 상태로 반환하여 무선 인계가 시작되지 않던 결함을 수정했습니다. 실차의 CarPlay 연결, 통화·오디오·HUD·재연결은 아직 검증하지 않았으므로 설치 중단 안내를 유지합니다.

## v0.3.35

- 처음 연결하는 무선 기기에 저장된 순정 PhoneProjection 프로필이 없으면, 연결 세대별 제한과 유효성 검사를 거쳐 순정 SPP 등록 경로를 요청합니다. 저장된 프로필의 유형에 따라 CarPlay와 Android Auto를 구분해 관찰하고 순정 연결을 요청합니다.
- 프로젝션 Wi-Fi의 `ConnectivitySSID`·`ConnectivityPSK` 존재 여부와 AP 진행 상태를 별도로 관찰합니다. 일반 핫스팟의 `SSID`·`preSharedKey` 값만으로 프로젝션 연결 준비 여부를 판단하지 않습니다.
- 호스트 테스트와 패키지 검사는 차량 연결 성공을 증명하지 않습니다. 순정 프로필 등록·연결 및 프로젝션 Wi-Fi 동작은 차량의 수락·활성 진단 로그로 확인하기 전까지 미검증입니다.

## v0.3.34

- 진단 수집 동작 `diag`를 추가했습니다. `GEN5W-ACTION`에 `diag`를 적고 USB를 꽂으면 아무것도 바꾸지 않고 설치 상태, Wi-Fi 인터페이스·드라이버, USB 마운트, 모듈 서비스 로그, 필터한 시스템 로그를 `GEN5W-REPORT/DIAG-번호.txt`에 저장합니다. 주소·네트워크 이름·기기 이름이 들어간 줄은 버리고, 설치 보고서(`STARTUP.txt`, `EXEC_LOG.txt`)는 덮어쓰지 않습니다.
- USB 루트에 `GEN5W-DEBUG-ON`이 있으면 설치가 끝날 때 `GEN5W-ACTION`을 `diag`로 바꿔 둡니다. 재부팅 후 같은 USB를 다시 꽂으면 설치 대신 진단을 저장합니다.
- USB 주행 진단 로그가 기록되지 않던 문제를 고쳤습니다. mksh에서 `|` 패턴이 비어 버려 장치 정보를 읽지 못했고, toolbox `df`에 없는 `-k` 옵션을 써서 여유 공간을 읽지 못했습니다. Android 4.4의 FUSE 보기(`/storage/usb0`) 뒤 `/mnt/media_rw` 마운트도 USB 장치로 확인되면 기록합니다. 기록하지 못하면 이유를 서비스 로그에 남깁니다.
- CarPlay 연결·HUD 동작 자체는 바꾸지 않았습니다. 실차 연결 실패 원인 확인용 진단 버전이며 실차 검증 전입니다.

## v0.3.33

- 요금소(`B2`)·휴게소/졸음쉼터(`B7`) 아이콘을 방향 없는 직진에 한해 시설명 문구로 표시하고, 고가차도·지하차도 진입(`57`/`58`, `5A`/`5B`) 및 옆길(`51`/`52`, `54`/`55`) 아이콘을 직진·완만 회전·KeepLeft/Right일 때 문구로 표시해 `LaneFrame`의 고가·지하 차선 강조 마스크(`0x43..0x46`)와 연동합니다. 일반 90° 좌우 회전·급회전·램프는 문구로 바꾸지 않습니다.
- 각도 필드가 없는 CarPlay 좌·우회전, 급·완만 회전, KeepLeft/Right에 타입 기본 아이콘을 쓰고, 네이버 CarPlay의 시계방향 교차로(`NoTurn(0) + Intersection(0) + ±45°/±90°/±120°`)도 해당 회전 아이콘으로 표시합니다. 각도 없는 회전교차로는 비워 둡니다.
- 방향을 모르는 일반 OffRamp(`8`)는 가운데 진출 아이콘(`A3`)으로, 목적지 안내 종료(`10`)는 목적지 아이콘(`70`)으로 표시합니다. 회전교차로(`junction 1` + `NoTurn`/`EnterRoundabout`/티맵 회전교차로 방향 타입 및 카카오 `EnterRoundabout` 로터리 각도)는 순정 `45°` 및 3사 앱의 `30°`/`45°` 각도표를 회전교차로 아이콘(`61..69`)으로 표시합니다. 삼거리·사거리 등 교차로 이름은 요금소·휴게소로 바꾸지 않습니다.
- 이 변경의 실차 표시는 확인하지 않았습니다. 검증 완료 전 차량에 설치하지 마세요.

## v0.3.32

- V039 순정 DiPO의 iAP2 type·통행 방향·junction·exit angle 조합을 그대로 옮기고, 도로명 어휘 추정·비정확한 각도 보간·순정에 없는 타입 대체를 제거했습니다.
- 네이버지도·티맵·카카오내비의 Android Auto 변환 코드와 `updateTrip` 호출을 추적하고, CarPlay setter 호출과 정적 분석 한계를 문서화했습니다.
- (v0.3.33에서 방향 없는 직진의 요금소·휴게소 문구 표시를 추가했습니다.) TG·IC·JC·휴게소 사용자 정의 그림이나 문구를 차량 전용 의미로 추정하지 않습니다. 검증된 명시적 클러스터 아이콘과 순정 램프 타입만 전달합니다.
- 고속도로 전용 `updateTPHighwayMode`는 앱 입력에서 V039 출력까지 이어지는 근거가 없어 호출하지 않습니다. 실제 차량 표시 검증 전에는 설치하지 마세요.

## v0.3.31

- 지도 앱 이름 문자열을 저장하지 않고 네이버·티맵·카카오·Apple 지도 구분 코드와 iAP2 입력 필드 존재 비트를 기록해, 입력과 실제 HUD 제출 아이콘·차선 프레임을 같은 시간축에서 대조할 수 있게 했습니다.
- Android Auto 보조 입력의 원본 아이콘·거리·도로명 존재 여부를 숫자로 기록하고, 휴대폰 운영체제와 지도 앱별 실차 검증표를 추가했습니다.

## v0.3.30

- 디버그 표식이 있는 USB에 HUD와 무선 연결의 숫자형 진단 정보를 제한된 용량으로 순환 기록하는 서비스를 추가했습니다. 이동 경로가 추정될 수 있으므로 공유 전에 내용을 확인하세요.
- Bluetooth 연결 해제 알림 누락 시 오래된 연결 후보를 정리하고, 진행 중인 순정 연결 요청과 겹치지 않도록 보완했습니다.
- 설치 작업의 복구 상태와 백업이 불완전하거나 확인할 수 없을 때 기존 자료를 보존하도록 점검과 설치를 보완했습니다.
- 블루링크 가입 안내 숨기기가 모든 V039 차에서 "순정 앱이 아니다"라며 건너뛰던 문제를 고쳤습니다. 확인에 쓰는 앱 파일 해시가 공식 V039 앱 파일과 달랐습니다. 건너뛸 때는 이 차의 해당 파일 해시를 로그에 남깁니다.
- USB 기록, 블루링크 안내 숨기기, 무선 연결 및 HUD의 실차 동작은 아직 확인하지 않았습니다. 검증 완료 전 차량에 설치하지 마세요.

## v0.3.29

- 무선 연결은 순정 PhoneProjection 경로를 유지하고, Core가 HUD 길안내를 받는 데 필요한 iAP2 Wi-FiInformation·RouteGuidance 기능 선언만 해시 검증 후 별도로 적용합니다. 구형 무선 제어 shim은 새 기능 선언에 포함하지 않습니다.
- 브리지 복구·제거·부팅가드가 새 route-only ODEX와 구형 shim을 구분해 순정 원본으로 되돌립니다. 점검 보고서도 두 상태를 따로 표시합니다.
- CarPlay 회전·거리·차선 HUD는 순정 목적지 안내 상태가 종료된 것으로 확인될 때만 출력합니다. 순정 과속·카메라 경고 API 및 음소거 상태는 변경하지 않습니다.
- 지도 화면을 닫았을 때의 상태 전환, 과속·카메라 경고와의 동시 표출, 무선 연결과 HUD 실차 동작은 아직 확인이 필요합니다. 검증 완료 전 차량에 설치하지 마세요.

## v0.3.28

- 무선 CarPlay 연결 요청을 V039 순정 PhoneProjection 경로로 통일했습니다. 이전 DiPO 무선 시작 수신기 패치는 제거하고, 별도 기능인 핸들 통화키 폴백만 유지합니다.
- 이전 두 DiPO 패치 버전을 모두 찾아 순정 백업으로 교체·복원하도록 업그레이드 검사를 보완했습니다. V035/V039 원본 ODEX와 해시를 대조했습니다.
- 실차 연결과 저장된 Wi-Fi 프로필 동작은 아직 확인하지 않았습니다. 실차 검증 전 설치하지 마세요.

## v0.3.27

- 무선 CarPlay 브리지가 V039 순정 PhoneProjection 화면과 같은 연결 요청을 사용합니다. 현재 사용자 프로필의 기기 주소·CarPlay 유형·무선 사용·자동 연결 설정이 모두 맞을 때만 요청하며, Wi-Fi 이름과 암호는 바꾸지 않습니다.
- V039가 같은 휴대폰을 `CONNECTING`으로 보고하면 요청을 중복 전송하지 않고 상태를 기다립니다. 다른 기기·취소·알 수 없는 상태와 요청 기한이 지난 작업은 닫힌 상태로 처리합니다.
- 별도 RFCOMM·iAP2·핫스팟 연결 경로를 무선 브리지에서 제거했습니다. 요청 전송과 순정 연결 완료를 구분해 기록합니다.
- 이전 브리지의 iAP2 서비스 ODEX 변경은 검증된 원본으로 복구합니다. DiPO 핸들 통화 키와 Android Auto GPM 패치는 별도 해시 검사·원복 절차로 남아 있습니다.
- 실차 연결, 저장된 Wi-Fi 정보 일치, 순정 수신 서비스의 실행 상태는 아직 확인되지 않았습니다. 실차 검증 완료 전에는 설치하지 마세요.

## v0.3.26

- USB 진단 기본 로그에 순정 `ConsentScreen` 기록과 시동 안내 타이머 판정·닫기 요청 결과를 추가했습니다. `GEN5W-DEBUG-ON` 파일로 상세 시스템 로그를 선택 수집하고, `GEN5W-DEBUG-OFF` 또는 ON 파일 삭제로 끌 수 있습니다.
- 시동 안내가 부팅 중 먼저 활성화되면 부팅 완료를 기다립니다. 기존 30초 대기 제한 때문에 느린 부팅에서 닫기 예약이 사라지던 경로를 제거했습니다. 실차 동작은 새 로그로 확인해야 합니다.

## v0.3.25

- Bluetooth 연결 시 오래된 서비스 UUID 캐시를 사용하지 않고 SDP 결과를 기다리도록 수정했습니다. 이미 연결된 휴대폰을 다시 찾은 경우에도 새 SDP 결과를 처리합니다. 실차 재연결은 확인이 필요합니다.
- 무선 연결 실패 시 휴대폰이 두 서비스를 모두 제공하면 다른 서비스로 다시 시도합니다. 실제 연결 성공 여부는 미확인입니다.
- 시동 안내의 화면 조건 실패를 구분해 기록합니다. 자동 전환 문제는 아직 확인 중입니다.
- 실차 시험 전 진단용 사전 공개 버전입니다.

## v0.3.24

- 실차 무선 연결 실패의 위치를 블루투스 소켓과 AP 보조 프로세스 단계로 구분해 기록합니다. 기존 오류의 정확한 원인은 아직 확인되지 않았습니다.
- 시동 안내의 상태 판정과 닫기 요청을 개인정보 없는 고정 문구로 기록해 진단을 돕습니다. 기존 안전 조건과 전환 동작은 유지합니다.
- 실차 검증 전 진단용 시험판입니다.

## v0.3.23

- 무선 브리지 시작 상태를 확인하고, 앱이나 AP 보조 프로세스가 반복해서 종료되면 세 번까지만 다시 시작합니다. 정상 실행 상태가 30초 유지되면 재시도 횟수를 초기화합니다.
- 브리지 진단에서 Gen5wWireless 로그를 수집하도록 필터를 보완했습니다. 기본형과 동글형에 공통 적용되며 실차 미검증입니다.

## v0.3.22

- 무선 브리지를 Android 앱 서비스와 Wi-Fi 권한 보조 프로세스로 분리했습니다. 기존 차량의 반복 종료 원인은 로그가 부족해 확정되지 않았으며 수정본은 실차 미검증입니다.
- 시동 안내 전환 시 운전자 프로필 상태가 확인되지 않으면 전환하지 않습니다. 점검과 설치 중 진행 알림을 추가했습니다.
- 실차 시험용 사전 공개 버전입니다. 일반 설치를 중단하고 검증 결과를 기다려 주세요.

## v0.3.21

- 2020 코나 HEV(V039, NEMESIS 1.16.3) 첫 실차 설치에서 오디오 모듈이 마지막 단계에서 실패했습니다. `/system`을 다시 읽기 전용으로 돌리는 명령이 "사용 중"으로 실패했기 때문이고, 설치기는 전부 이전 상태로 되돌렸습니다. 이제 오디오·브리지·동글 모듈도 무선 모듈처럼 세 번 다시 시도하고, 그래도 안 되면 경고만 남깁니다. 변경은 이미 저장돼 있고 설치 후 재부팅하면 읽기 전용으로 돌아옵니다.

## v0.3.20

- 점검이 내장 Wi-Fi를 제대로 확인합니다. Wi-Fi가 꺼져 있고 동글도 없으면 최대 8초 켰다가 다시 끄고(`wifi_probe`), 파일은 쓰지 않습니다. 다시 안 꺼지면 경고합니다. 2020 코나 HEV(V039)에서 `wifi_probe=found`로 확인했습니다.
- 같은 기능을 바꾸는 NEMESIS 스토어 패키지(`wireless.projection`, `local.hkmc.factory82`, `enhanced.projection`, `projection.tbt`)와 같이 설치되지 않게 했습니다. 점검은 설치를 막고, 각 모듈의 `depends=`에도 적어 NEMESIS 1.16이 양쪽 설치를 거부합니다.
- 시동 안내 타이머가 부팅이 끝난 뒤에 닫기 신호를 보냅니다(부팅 전 신호는 Android가 거부). 최대 30초 기다리고, 그 사이 다른 일이 생기면 보내지 않습니다.
- 모듈마다 `package-version`과 한 줄 설명을 넣어 1.16 My Packages에 보입니다. NEMESIS 자체 패키지(`nemesis.update-monitor`, `usb-handler`)는 "다른 패키지" 경고에서 뺐습니다.

## v0.3.19

- NEMESIS 1.16에서 Manager의 **Run USB NEMESIS.sh** 버튼이 없어져, 이전 USB(`type=open`)는 Manager만 열고 실행할 방법이 없었습니다. 이제 USB의 `NEMESIS.data`가 `type=execute`라서 꽂으면 NEMESIS가 실행할지 묻고, **예**를 눌러야 실행합니다(1.15에서도 같음).
- 1.15는 Android가 안 켜진 상태에서는 묻지 않고 실행하므로, `NEMESIS.sh`가 `sys.boot_completed`를 확인해 차가 완전히 켜지기 전에는 거부합니다. `NEMESIS.emergency`는 넣지 않습니다.

## v0.3.18

- NEMESIS 1.16.3에 맞췄습니다. 1.16부터 NEMESIS가 제거 전 검사를 직접 다시 돌리고, 실패하면 제거를 멈춥니다. 우리 설치기는 이전 빌드의 검사가 거부했을 때 이 묶음의 검증된 검사로 순정을 복원한 뒤, 그 경우에만 `--force`로 제거를 마칩니다(1.15에서는 필요 없어 쓰지 않음). 각 모듈의 제거 검사가 두 번 돌아도 성공하는지 테스트를 더했습니다.
- 점검 결과(`CHECK.md`, `CHECK.txt`)와 설치 로그(`ISSUE.md`)에 **NEMESIS 버전**을 적습니다. 1.15에는 버전 명령이 없어 "확인 불가(1.15 이하일 수 있음)"로 나옵니다.
- README에 코드 대조·실차 확인한 NEMESIS 버전 표를 두고, 결과·버그·포팅 이슈 양식에 NEMESIS 버전 칸을 더했습니다.

## v0.3.17

- 문서 정리입니다(설치 동작 변경 없음). 설치 ZIP에는 설치·사용·복구에 필요한 문서 11개만 넣고, 개발 문서는 저장소에만 둡니다. ZIP 안에서 빠진 문서로 가는 링크는 GitHub 페이지로 연결합니다. 같은 문서를 이름만 바꿔 한 번 더 넣던 `처음설치.md`·`사용방법.md`·`라이선스와소스.md`를 뺐습니다(같은 내용은 `docs/`에 있음).
- 더 이상 맞지 않거나 내부용이던 문서를 지웠습니다: 작업 계획서(`docs/superpowers/plans/`), 비공개 시절의 공개 준비 메모, 후원 설정 메모, 구현하지 않은 부트 안전장치 보강 계획, 개발 도구용 `AGENTS.md`.

## v0.3.16

- 유선(케이블)만 쓰는 사람에게는 Wi-Fi·동글과 관계없이 기본형을 쓰고, 무선 설정까지 순정으로 두려면 `GEN5W-ACTION`에 `wired-only`를 적으라고 점검 결과(`CHECK.md`)·README·설치 가이드·릴리스 노트에서 안내합니다. 설치 가이드의 작업 표에 `wired-only`를 추가했습니다. 설치 동작 변경은 없습니다.

## v0.3.15

- **점검 후 맞는 버전 설치:** 릴리스에 읽기 전용 점검 ZIP `gen5w-kr-check.zip`을 함께 올립니다. 점검 결과(`CHECK.md`)가 내장 Wi-Fi와 지원 USB 동글 유무로 받을 버전(기본형/동글형)을 알려 줍니다. 전에는 릴리스에 없는 안전판을 권장하던 문구를 고쳤습니다.
- **동글형의 내장 Wi-Fi 확인:** 새로 설치할 때 내장 Wi-Fi가 확인되면(꺼져 있으면 최대 8초 켰다가 다시 끔) 아무것도 바꾸지 않고 멈추고 기본형을 안내합니다. USB에 빈 파일 `GEN5W-FORCE-DONGLE`을 두면 그래도 동글을 씁니다. 업데이트·원복은 다시 확인하지 않습니다.
- **결과 화면 안내:** 기본형에서 내장 Wi-Fi를 찾지 못해 무선을 뺐으면 `RESULT.html`·`RESULT.md`와 알림에서 동글형을 안내합니다. 결과에 사용한 버전(기본형/동글형)도 적습니다.
- 릴리스 노트와 README·설치 가이드를 "① 점검 → ② 설치" 순서로 정리하고, 설치에 필요 없는 파일을 구분했습니다. README에 스타 요청을 넣었습니다.
- 실차 미확인입니다.

## v0.3.14

- 문서만 바뀌었습니다(설치 동작 변경 없음). 잘 됐든 안 됐든 결과를 알려 주는 "설치 결과 공유" 이슈 양식을 추가했고, README·설치 가이드·이슈 양식에서 USB의 `GEN5W-REPORT` 로그(ISSUE.md, EXEC_LOG.txt, STARTUP.txt, 점검 때 CHECK.md·CHECK.txt)를 함께 올려 달라고 안내합니다. `logcat`·`dmesg` 같은 원시 시스템 로그는 계속 받지 않습니다.

## v0.3.13

- 저장소 공개에 맞춘 정리입니다(설치 동작 변경 없음). README를 다시 구성했습니다: 주요 기능, 다운로드, 설치 순서, 복구의 한계, 공개 저장소 안내(비공식·제조사 파일 없음·이슈에 개인정보 금지·보안 제보·GPL 소스 요청), 개발 후원.
- 동글 패키지의 GPL 서면 약속 연락처를 이 저장소 이슈("GPL source request")로 바꿨습니다.
- 이슈 양식에서 동글형을 "개발 중"이 아닌 정식 배포판으로 표시했습니다.

## v0.3.12

독립 검토(정책·문서, 차에서 도는 코드)에서 나온 문제를 고쳤습니다. 정상적인 V039 첫 설치에는 동작 변화가 없습니다.

- 부트가드를 돌리는 브리지가 설치되지 않으면(대상 ODEX를 알아보지 못해 브리지가 빠진 경우) 무선·오디오·동글 변경을 커밋하지 않고 원래대로 되돌립니다. 전에는 부팅을 세는 쪽 없이 부트가드만 켜진 채 끝날 수 있었습니다.
- 제거: 공식 펌웨어 업데이트 뒤처럼 오디오 라이브러리를 알아보지 못해도 제거가 끝까지 됩니다. 전에는 제거 마지막의 부트가드 준비가 실패해 모든 모듈을 다시 설치했습니다.
- 설치·업데이트 시작 단계(백업 스냅샷)에서 실패하면 재부팅 억제 파일을 지웁니다. 남아 있으면 무선 연결이 조용히 멈췄습니다.
- 원복 중 이전 무선 빌드가 "적용 안 됨"으로 답하면 원복 전체를 멈추지 않고 그 모듈만 순정으로 두고 유선 전용으로 돌립니다.
- 원복(`rollback`)도 설치·제거처럼 콜드 부팅합니다.
- 동글 패키지도 단독 설치를 거부합니다. 동글 차단 파일을 쓰지 못하면(저장 공간 부족 등) 표시를 남겨 다음 부팅에 다시 차단하고 이번 부팅에는 로딩하지 않습니다.
- `HKMC_GPM.odex`가 없는 기종에서 부트가드 복구가 항상 거부되던 문제를 고쳤습니다(V039 코나에는 해당 파일이 있음).
- 시동 안내 타이머: logcat이 다시 시작되며 예전 로그를 다시 읽을 때, 이미 처리한 시각 이전의 줄은 건너뜁니다. 예전 상태 줄로 지금 닫으면 안 되는 화면을 닫는 일을 막습니다.
- 문서: README의 오래된 버전 표기, Wi-Fi 확인이 불확실할 때의 동작(기존 검증된 설정 유지), `GEN5W-WIFI-CLIENT` 위험 안내, 부트루프 원인을 단정하던 표현(원인 미확정), 콜드 부팅·Dalvik 캐시·`EXEC_LOG.txt`·`wired-only`/`check` 실행 메뉴·지원 펌웨어 범위·GPL 서면 약속(원본은 요청자에게 개별 전달, 공개 재배포 안 함) 설명을 바로잡았습니다.

## v0.3.11

- 무선 설정·브리지·오디오 패키지를 릴리스 ZIP 없이 하나씩 따로 NEMESIS로 설치하면 거부합니다. 따로 설치하면 부트가드(부팅 반복 시 순정 복구)를 준비하지 않은 채 재부팅했습니다. 릴리스 ZIP으로 하는 설치·업데이트·제거·원복은 그대로입니다. 거부는 Wi-Fi 점검 등 어떤 변경보다 먼저 일어납니다.

## v0.3.10

- 동글형: 동글 드라이버를 올리는 중 헤드유닛이 재시작되면 다음 부팅부터 동글 드라이버를 자동으로 올리지 않습니다. 드라이버는 부팅이 끝난 뒤 올라가서 부트가드가 이런 재시작을 세지 못했고, 같은 일이 매 부팅 반복될 수 있었습니다. 멈추면 화면에 안내가 뜨고, 동글을 뽑았다 다시 꽂으면 한 번 더 시도합니다. 드라이버를 올리고 60초 안에 시동을 끈 경우에도 멈출 수 있으며, 같은 방법으로 풀립니다. 표준판은 바뀌지 않습니다. 차에서는 아직 확인하지 않았습니다.

## v0.3.9

- GPL 소스 제공 방식을 바꿨습니다(동작 변경 없음, 차에 설치되는 파일 동일). 현대모비스 커널 소스에는 Telechips가 "기밀·재배포 금지"로 표시한 파일이 섞여 있어, 우리가 다시 올리지 않고 공식 다운로드 주소와 SHA-256만 안내합니다. `gen5w-kr-dongle-gpl-source.tar.xz`에는 우리가 제공할 부분(V039 커널 설정, 빌드 스크립트, 대리 모듈 소스)과 그 안내만 남겼습니다. 주소를 쓸 수 없게 되면 서면 약속에 따라 직접 제공합니다.

## v0.3.8

- 라이선스 보강(동작 변경 없음, 차에 설치되는 파일 동일). 동글형의 커널 모듈은 GPL-2.0이라 대응 소스를 함께 제공해야 합니다. 이제 릴리스마다 `gen5w-kr-dongle-gpl-source.tar.xz`(커널 소스, 사용한 모비스 커널 소스, V039 커널 설정, 빌드 스크립트, 펌웨어 소스)를 함께 올립니다. 이 소스로 다시 빌드하면 배포 모듈 9개가 바이트 단위로 같습니다.
- 동글 패키지에 `licenses/`(GPL 2판 전문, 펌웨어 라이선스, 서면 소스 제공 약속)를 넣었습니다. 설치 동작에는 쓰이지 않습니다.
- 동글 펌웨어(`htc_9271.fw`, `htc_7010.fw`)의 출처를 확인했습니다. Debian `open-ath9k-htc-firmware` 1.4.0 패키지 파일 그대로이며, 빌드와 CI가 이 해시를 확인합니다. 드라이버가 요구하는 펌웨어 버전(1.3 이상)을 만족합니다(1.4).
- 대리 모듈 `bcmdhd.c`와 빌드 파일을 커널과 같은 GPL-2.0-only로 표시했습니다. 동글 빌드 스크립트는 GPL-2.0-only 또는 GPL-3.0-only입니다.
- NOTICE에 상표 고지와 동글판 오픈소스 고지를 추가했습니다.

## v0.3.7

- 헤드유닛에 없는 명령을 쓰던 곳을 고쳤습니다. 헤드유닛(Android 4.4 toolbox, mksh R43)에는 `printf`·`head`·`cut`·`sed`·`tr`·`md5sum`이 없고, `mv -f`·`cmp -s` 옵션도 받지 않습니다. v0.3.6까지는 PC 모의 시험에서만 통과했고, 차에서는 설치 마지막의 부트가드 준비가 실패해 설치·업데이트·제거가 원래대로 되돌아갔을 것입니다(차는 바뀌지 않음). 부팅 시 부트가드 기록, 무선 설정 교체, 블루링크·동글 설치, 부트가드 복구 비교, 점검·결과 보고서도 같은 이유로 실패하거나 값이 비었을 것입니다. 이제 셸 내장 기능(`print`, `read`, `${…}`)과 헤드유닛에 있는 명령만 씁니다.
- 같은 일이 다시 생기지 않게 CI가 차에서 실행되는 모든 스크립트의 명령과 옵션을 헤드유닛 목록과 대조하고, 모의 시험도 헤드유닛에 없는 명령을 쓰면 실패합니다. 헤드유닛의 실제 셸·toolbox로 확인하는 로컬 검사(`tools/unit-real-check.sh`)도 추가했습니다.

## v0.3.6

- 시스템 재설치 뒤 정리: 헤드유닛 시스템을 다시 설치하면 `/system`은 순정으로 돌아가지만 `/data`에는 이전 설치 기록과 설정이 남습니다. 이제 제거하거나 다시 설치할 때 이 남은 기록을 지웁니다. 무선 모듈이 바꿨던 `persist.ium.support`, `persist.wifi.state`(Wi-Fi 클라이언트 선택 시)도 처음 값으로 돌립니다. 동글형은 이 상황에서 제거·재설치가 막히던 문제를 고쳤고, `persist.gen5w.wifi.backend` 설정도 지웁니다.
- 남은 기록은 우리 변경이 `/system`에 살아 있지 않을 때만 지웁니다. 변경이 남아 있는데 시스템 백업이 없으면 지금처럼 거부하고 기록을 보존합니다. 예전 방식(`saved`) 무선 백업은 계속 지우지 않습니다.
- 통합 설치기: 설치된 이전 빌드의 제거 점검이 이 상황을 몰라 거부하면, 이번 번들의 검증된 제거 점검으로 다시 판단합니다. 둘 다 거부하면 지금처럼 멈추고 원복합니다.
- 오디오·브리지 제거: 다른 펌웨어로 바뀐 뒤에도 "지원 안 함"으로 멈추지 않고, 남은 기록만 지우고 끝냅니다.

## v0.3.5

- 무선 설정이 `build.prop`·`featurexml.cfg`·기능 선언 파일을 쓸 때 옆에 임시 파일로 다 쓴 뒤 한 번에 바꿔치기합니다. 쓰는 중 전원이 끊겨도 반쪽 파일이 남지 않습니다(설치·제거·복구 모두).
- 부트가드가 동글형의 `/system/wifi/bcmdhd.ko`도 순정으로 되돌립니다. 백업이 순정 해시와 맞을 때만 되돌리고, 맞지 않거나 없으면 아무것도 바꾸지 않고 수동 복구 필요로 멈춥니다.

## v0.3.4

- 블루링크 월간 가입 안내 숨기기를 기본형·동글형에 기본으로 넣었습니다. 따로 받던 `gen5w-kr-bluelink.zip`은 없앴습니다. 안전판에는 넣지 않습니다. 통합 설치의 제거·되돌리기에 같이 포함됩니다.

## v0.3.3

- 블루링크 월간 가입 안내 숨기기 옵션 추가(`gen5w-kr-bluelink.zip`, 따로 설치). 미가입 차에서 한 달마다 뜨는 "서비스 가입 안내" 화면의 다시 보기 시각을 2100년으로 둡니다. `/system` 파일은 바꾸지 않고, 순정 V039 블루링크 앱에서만 설치되며, 제거하면 원래 값을 되돌립니다. 가입·서비스 기능에는 영향이 없습니다. 실차 미검증. 자세한 내용은 `docs/bluelink.md`.

## v0.3.2

- 업데이트: 다음 버전이 나와도 설치가 막히지 않습니다. 이전 빌드가 먼저 자기 제거 절차로 순정 파일을 되돌린 뒤 새 빌드를 점검·설치합니다. 새 빌드가 지원하지 않는 모듈은 이전 빌드를 그대로 두고, 그 밖의 실패는 전체를 되돌립니다. 동글형은 업데이트할 때 동글을 꽂지 않아도 됩니다.
- 정리: 예전 방식 이관용 코드를 지웠습니다(SystemUI·services.odex 패치 모듈, 개인용 안내 복원 모듈, 핫스팟 복구 동작, 동글 HAL 어댑터). 이 방식으로 설치된 차가 없습니다. 기능은 그대로입니다.
- 부트가드는 순정으로 두는 `services`·`SystemUI` Dalvik 캐시를 더 이상 지우지 않습니다.

## v0.3.1

- 시동 주의 안내: 3초를 기다리지 않고 확인 버튼이 활성화되자마자 넘깁니다. 순정이 버튼을 활성화하며 남기는 타이머 판단이 순정 조건을 통과할 때만 닫고, 운전자 프로필이 선택되지 않은 상태(`mInitDriverIdx : -1`)에서는 닫지 않습니다.

## v0.3.0

모든 판이 부팅에 쓰이는 시스템 파일(`services.odex`, `SystemUI.odex`, `libhardware_legacy.so`)을 바꾸지 않습니다. 기능은 유지합니다. 실차 미검증.

### 동글형: 순정 Wi-Fi HAL을 바꾸지 않음
- `libhardware_legacy.so`(zygote·system_server가 올리는 라이브러리) 교체를 없앴습니다. 대신 순정이 Wi-Fi를 켤 때 올리는 `/system/wifi/bcmdhd.ko`를 동글 연결용 대리 모듈로 바꿉니다. 이 파일은 부팅 중에 쓰이지 않습니다.
- 동글형은 내장 Wi-Fi가 없는 차용입니다. 설치한 동안에는 내장 Wi-Fi 대신 동글을 씁니다.
- 부팅은 순정(유선)으로 하고, 부팅이 끝난 뒤 지원 동글이 확인되면 그때 드라이버를 올립니다. 동글 Wi-Fi(`wlan0`)가 없으면 무선 연결을 시작하지 않고 유선으로 동작합니다.
- 이전 동글형(HAL 어댑터)은 업데이트 때 그 모듈의 제거 절차로 순정 HAL을 되돌린 뒤 새 방식으로 설치합니다.

### 시동 안내 3초 자동 전환: `SystemUI.odex` 없이 동작
- 기본형·동글형이 더 이상 `SystemUI.odex`를 패치하지 않습니다. 새 서비스 모듈(`gen5w.kr.timer`)이 SystemUI의 타이머 판단 로그를 따라가서 순정 조건이 통과했을 때만 3초 뒤 순정 닫기 요청을 보냅니다.
- 순정 타이머를 취소하는 상황(후진, 통화 조건, 언어 선택, 사용자 확인 등)에서는 같이 취소합니다. 확인된 순정 SystemUI가 아니거나 로그 형식이 다르면 순정 10초가 그대로 적용됩니다.
- 이전 시동 안내 패치는 업데이트 때 그 모듈의 제거 절차로 순정 `SystemUI.odex`를 되돌립니다. 안전판은 계속 순정 10초입니다.

### 기본형·동글형 핫스팟: `services.odex` 없이 동작
- 핫스팟 프로필 패치(`services.odex`)를 더 이상 설치하지 않습니다. 모든 무선 판이 맞춤 모드로 순정 Wi-Fi 기능을 써서 CarPlay 핫스팟을 켭니다.
- 켜진 직후 일반 핫스팟 이름·암호를 원래대로 다시 저장해 일반 핫스팟과 CarPlay 설정을 따로 유지합니다.
- 이전 핫스팟 모듈은 업데이트 때 그 모듈의 제거 절차로 순정 `services.odex`를 되돌립니다. 기본형·동글형은 일반 핫스팟 메뉴(핫스팟 기능 선언)를 유지합니다.

### 안전판 `gen5w-kr-safe.zip`
- 유선 HUD(bridge·core)만 설치하고 Wi-Fi·핫스팟·무선 오디오·SystemUI 안내 타이머는 설치하지 않으며 이미 있으면 순정 복원
- 부트가드 한도 2회
- 설치하지 않은 모듈의 대상 파일이 순정으로 확인되지 않으면 설치를 끝내지 않음

### 설치 전 점검 `gen5w-kr-check.zip`
- 읽기 전용: 대상 파일 순정 여부, 무선 조건, 이전 설치·부트가드 상태를 USB에 기록하고 설치 가능 여부를 판정
- 안전판·무선 안전판은 같은 빌드의 점검 보고서가 있고, 설치 직전 다시 점검한 상태가 보고서와 정확히 일치할 때만 설치

### 무선 안전판 `gen5w-kr-safe-wireless.zip`
- 시동 동의 화면(SystemUI)은 순정 유지, 무선 CarPlay·Android Auto는 유지
- Wi-Fi 클라이언트 켜기(`GEN5W-WIFI-CLIENT`) 거부, 부트가드 한도 2회
- `services.odex`(system_server) 순정 유지: 핫스팟은 연결 시 순정 Wi-Fi 서비스로 CarPlay 이름·암호를 넣어 켜는 맞춤 모드. 차 일반 핫스팟 이름·암호가 CarPlay용 값으로 바뀜
- 핫스팟 기능 선언(`wifihotspot.xml`)은 넣지 않음. 이전 `services.odex` 패치가 있으면 설치 거부
- 맞춤 모드에서 bridge가 핫스팟 모듈을 기다리느라 시작하지 않던 문제 수정
- 핫스팟을 켠 뒤 저장된 켜짐 상태를 지워, 다음 부팅 중 system_server가 직접 핫스팟을 켜지 않게 함
- 핫스팟 시작 가드: 핫스팟을 켜는 도중 재부팅이 3번 연속 나면 무선을 자동으로 끄고 유선만 유지(점검 보고서에 표시, 재설치로 초기화)
- CarPlay 이름·암호를 hostapd 설정에 안전한 값만 받도록 검사 강화

### 부트가드
- 안내 타이머가 설치되지 않은 구성(유선 전용·안전판)에서도 SystemUI를 확인 도구로 검증하고 복구하도록 수정. 이전에는 이 구성에서 복구가 거부되어 부트가드가 동작하지 않았음
- 커널 boot_id를 못 읽을 때 tmpfs 부팅별 id로 중복 카운트 방지

### HUD
- 보조 Android Auto 회전 캐시 분리, HUD 상태에 AA 표시

## v0.2.2

### 부트루프 자동 복구 (gen5wkr.bootguard)
- 설치 완료를 기록하기 전에 `gen5wkr.bootguard`를 원자적으로 무장(`armed`/`count`/`max`)하고, 무장 실패 시 커밋·재부팅을 진행하지 않음(fail-closed)
- 매 부팅 시도를 세고(boot-id로 중복 방지), `sys.boot_completed` 미도달이 설치 때 무장한 한도를 넘으면 boot-critical ODEX(`services`/`SystemUI`/`Iap2ServerApp`/`HKMC_DiPO`/`HKMC_GPM`)와 `libCarPlayAudio.so`를 순정 백업으로 **바이트 비교 복원** + 해당 Dalvik 캐시 삭제 후 콜드부팅
- 정상 부팅 완료 시 그 부팅의 연속 실패 카운터만 0으로, 가드는 다음 시동까지 무장 유지(사용 중 재부팅 뒤 다음 시동 반복 실패도 복구). 가드가 있는데 무장 안 됐으면 서비스 시작 거부
- 복구 성공만 `recovered` 기록, 실패는 `recovery-required`로 추가 재부팅 중단
- 검증: `tests/bootguard.sh`(복구·캐시 삭제·fail-closed), `tests/bootguard-runtime.sh`(카운트·한도·boot-id·mark-ok)

### 복구·안전 문서
- 설치 전 복구 준비 체크리스트 `docs/pre-install-recovery-checklist.md`(공식 SW USB + recovery 진입 확인이 소프트 벽돌 백스톱, HW/부트로더 손상은 물리 정비)
- 부트 안전장치 추가 보강 계획 `docs/boot-safety-reinforcements.md`(R1 첫 콜드부팅 엄격화, R2 카운트 조기 훅, R3 provisional, R4 boot-critical 표면 축소; R2/R4는 미구현 명세)
- `docs/boot-safety.md`, `docs/bootloader-recovery.md`(PC fastboot 복구 경로, 공개 패키지는 LK/부트로더 미변경)

### 기타
- 핫스팟 프로필·notice·bridge 서비스 경로 보강(진행 중 작업 포함)

## v0.2.1

### 안드로이드 오토 한국 특화 6대 도로유형 아이콘 보정 및 보조 입력 파이프라인 (Sec 4-1)
- `ClusterIcon.refineManeuver` 추가: 회전 enum과 도로명 텍스트 어휘 분석을 결합해 한국 도로 환경 6대 특수 아이콘(지하차도·고가차도 진입/옆길, 터널, 요금소, 휴게소, 고속도로 IC/JC)으로 보정
- `CoreService`의 보조 TBT 브로드캐스트(`kr.gen5w.action.AA_TBT`) 및 로컬 소켓(`gen5wkr.aa.tbt`) 리시버에 보정 파이프라인 연결 (순정 `HKMC_GPM` 단독 실행 시에는 내장 `GpmNaviTBTManager`의 기본 TBT 경로 사용)

### HUD 미디어/음악 곡명 OSD 일시 표출 (Sec 3-4)
- 음악 재생/곡 변경 브로드캐스트(`com.android.music.metachanged`, Spotify 등) 및 `kr.gen5w.action.MEDIA_TRACK` 수신 시 HUD 상단에 `[음악] 곡명 - 아티스트`를 3초간 일시 표출
- 3초 경과 후 활성 CarPlay 안내 또는 보조 AA 안내 상태로 자동 복귀하는 비간섭 OSD 스케줄러 구현

### 보조 차선 가이드(Lane Guidance) 인코딩 및 고속도로 프레임 유틸리티 (Sec 3-2, 3-3)
- `LaneFrame.encodeSimple` 구현: 차선 수, 추천 주행 차로, 차로별 진행 방향 데이터를 81바이트 순정 F1 클러스터 프레임으로 인코딩 (`kr.gen5w.action.AA_LANE` 및 `gen5wkr.aa.tbt`의 `LANE:` 보조 입력용)
- `HighwayFrame` 유틸리티: IC, JC, 요금소, 휴게소 어휘 분류 및 16비트 거리 클램핑 지원 (V039 `ClusterService.sendTPHighWay()`는 빈 메서드이므로 실차 클러스터 표출은 1차 회전 아이콘과 `TurnFrame`/`CrossroadName` 사용)
- `TurnFrame.tbtDistanceValue`/`tbtDistanceScale`: 1,000m 이상 장거리를 km 단위(`scale=1`)로 변환하여 V039 `ClusterService` 16비트 변환 잘림 방지, `combiSideStreet`는 순정 허용 범위(`0~4`)에 맞춰 `0` 전달

### 콜드 부팅 시 핫스팟/Wi-Fi 핸드셰이크 지연 단축 및 자동 재시도 가속화 (Sec 4-2)
- `packages/hotspot-match/svc/match.sh`: 콜드 부팅 시 6초 고정 슬립 대신 1~2초 프로그레시브 능동 폴링으로 전환하여 Wi-Fi 서비스 기동 즉시 AP 준비 상태 감지
- `packages/wireless-bridge/scripts/service.sh`: 초기 부팅 재시도 백오프 상한을 30초에서 5초로 단축하여 스마트폰 무선 연결 지연 해소

### 유선 ↔ 무선 전환 (Handoff)의 매끄러운 자동 천이 (Sec 4-3)
- `WirelessBridge`에 `android.hardware.usb.action.USB_STATE` 리시버 추가: USB 케이블 탈착 즉시 0초 단위 감지
- USB 분리 시 즉시 RFCOMM 블루투스 스캔 및 무선 세션 복구 트리거(`scan()`, `session.tick()`)
- 유선 연결 감지 대상에 Apple(`0x05ac`) 외 Android Auto AOA(`0x18d1`) 추가로 유선 연결 시 충돌 없는 양보 보장

### USB Wi-Fi 외장 동글 지원 (동글형 배포판 통합) (Sec 3-1)
- `tools/integrated/build.py`에 `--variant dongle` 빌드 옵션 통합: 빌드 시 `gen5w.kr.dongle.zip` 자동 패키징 및 USB 통합 설치본 구성 지원
- `tools/integrated/common.sh`에서 `VARIANT=dongle` 및 `BACKEND=dongle` 런타임 수명주기, 드라이버 모듈 백업/원복 완벽 지원

### 타 차종 바이너리 레시피 및 ccNC 플랫폼 비교 분석 (Sec 3-5)
- K5 DL3 HEV, EV6, 아이오닉 5(NE EV) 등 Gen5W 타 차종 포팅 구조, 체크섬 및 ProGuard 오프셋 매핑 분석 문서화 (`docs/porting.md`)
- 차세대 ccNC (Android Automotive OS 10/12, AAOS 표준 계기판 서비스) 아키텍처 및 Gen5W와의 차이점 정리

---

## v0.2.0

### 안드로이드 오토(Android Auto) 순정 계기판·HUD TBT 연동 (P3 완료)
- 스마트폰에 별도 보조 앱 설치 없이 순정 네이티브 프로젝션 규격(NavigationStatusService)을 통한 TBT 연동
- 순정 Google Projection 모듈(`/system/app/HKMC_GPM.odex`)의 `stepofspec == 999` 분기를 `gpm-patch-v039`로 우회하여 순정 `GpmNaviTBTManager` 활성화
- Google 지도, 티맵, 네이버 지도, 카카오내비의 회전 아이콘, 2nd TBT 및 남은 거리를 순정 계기판과 HUD에 직결 표출
- `CoreService`에 안드로이드 오토 보조 브로드캐스트(`kr.gen5w.action.AA_TBT`) 및 로컬 추상 소켓(`gen5wkr.aa.tbt`) 인터페이스 추가

### 2nd TBT(다음 연속 회전 안내) 지원 (P2 완료)
- `GuidanceSession`에서 차기 회전(current[1])을 파싱하여 2nd TBT 아이콘 생성
- `NavigationCluster.updateTPTurnListNew`의 2번째 슬롯과 `updateTBTInfo`의 2번째 파라미터(`sideStreet`)에 2차 회전 아이콘 코드 전달 (`combiSideStreet`는 V039 허용 범위 `0~4`에 맞춰 `0` 전달)
- 계기판 및 컴바이너 HUD의 2차 분기 안내 슬롯 지원

### 6대 도로 유형 및 내비 3사 입력 어휘 매핑 보완
- 지하차도, 고가차도, 터널, 요금소(TG), 휴게소/졸음쉼터, 고속도로 IC/JC 어휘 전수 지원
- 네이버 지도 공백 분리형, 티맵 붙여쓰기형, 카카오내비 방향 지시형 어휘 및 축약어(`TG`, `IC`, `JC`)를 합성 입력으로 처리
- 일반 교차로 회전과 고속도로 램프 진입 간의 키워드 충돌 방지 로직 적용
- 앱별 실제 입력과 실차 출력은 별도 검증 대상으로 유지

### 안전 및 안정성 강화
- `HKMC_GPM.odex` 원본을 `/system/etc/gen5w-kr-backup/bridge/gpmoriginal` 및 `/data/nemesis/backup/gen5w.kr.bridge/gpmoriginal`에 영구 보존
- 원자적 교체(`mv`), 언인스톨 시 원본 100% 복원, 비정상 중단 시 자동 롤백 라이프사이클 구현
- 순정 내비 유휴 시 `SOUND_ON` 브로드캐스트 재요청 및 클러스터 경고 채널 비간섭 유지 (실차 과속·카메라 경고 동시 표출은 실차 확인 대상)
- 회전교차로 미확인 각도 시 안전을 위한 클리어 처리 보장

## v0.1.2

- 꺼진 Wi-Fi를 없는 장치로 오판하지 않도록 감지와 일시 활성화·복원 처리 수정
- 기본형에 지원 사양의 순정 안내 타이머 10초→3초 적용, 완전 생략 기능은 로컬 전용으로 분리
- 일반 핫스팟 설정을 보존하고 CarPlay 모드에서 별도 접속 정보를 선택
- 지원 원본·WPA2·재부팅 완료를 확인한 뒤 무선 AP 시작
- 핫스팟 실행 경로 수정, 부팅 시 자동 설정 덮어쓰기 제거
- HUD 순정 경고 API 확인 상태 표시, 실제 카메라 정보 표시는 미확인
- USB 동글 드라이버 재현 빌드 도구 추가, 차량 Wi-Fi 연동은 개발 중

## v0.1.1

- 순정 내비 경로 안내 중 CarPlay HUD 출력·지우기·재시도 보류
- 순정 안내 종료 후 최신 CarPlay 안내 복귀, 조회 실패 시 순정 우선
- 결과 문서에 HUD 최근 출력 상태 표시

- 미지원 기능을 제외하고 지원 기능만 자동 설치
- 무선 변경을 원복하고 유선 HUD·독립 기능을 유지하는 유선 전용 전환 추가

- 차량 셸에서 무선 기능을 잘못 판정할 수 있는 검사식 수정
- 실행 초기에 실패해도 USB에 실행 상태 기록
- 차량에 없는 dirname 명령 의존 제거

- 설치·사용·지원 요청 안내 정리
- 현재 코드에 맞춰 설계·설치·검증 문서 갱신
- 문서 목록과 공개 전 확인 사항 추가

## v0.1.0

- 기본형과 시동 안내 생략형 배포
- 무선 연결, 핫스팟 정보 맞춤, CarPlay HUD 길안내
- 기존 설치 이관과 자동 복구
- 기능별 적용 결과와 진단 로그 생성
- 한국 내수용 차종 지원 요청과 GitHub Sponsors 연결
# Recovery USB follow-up (after v0.3.61-rc.1)

- Add explicit stock recovery without reinstalling prior hotspot packages; retain the snapshot and fail closed on verification/finalization failure.
- Detect pending recovery before supported-runtime installation, require a different boot before installing, and try stock recovery once if installation and snapshot rollback both fail.
- Keep legacy installation refused: recover first, update official NEMESIS separately, then install.
- Support Android toolbox file-size output without a hard-link-count column in private error persistence.
