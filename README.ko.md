# SurveyHub

**안드로이드 태블릿에서 오프라인으로 설문을 받고, 블루투스로 수집합니다.**

[English](README.md)

환자는 대기실의 키오스크 태블릿에서 설문지를 작성합니다. 완료된 설문은
태블릿에 저장된 뒤 블루투스 저전력(BLE)으로 직원용 **허브(Hub)** 태블릿에
전송되고, 허브에서 채점된 다음 스프레드시트로 내보내집니다. 이 시스템은
Wi-Fi, 인터넷, 서버를 전혀 사용하지 않으므로 환자 데이터는 진료실의
태블릿과 사용자가 지정한 내보내기 폴더 밖으로 나가지 않습니다.

이 저장소는 저희 논문과 함께 공개하는 참조 구현입니다.
완성된 제품이 아니라 **각자 상황에 맞게 고쳐 쓰는 출발점**입니다. 어느 진료과,
어떤 설문지, 어떤 안드로이드 태블릿에도 적용할 수 있습니다.

![A. 데이터 경로: 명단은 데스크톱 PC에서 USB로 허브에, 허브에서 블루투스로 환자용 태블릿에 갑니다. 설문은 블루투스로 허브에 돌아오고, 일별 파일은 매주 데스크톱 PC로 옮겨집니다. B. 허브-스포크: 허브 범위 안의 태블릿이 직접 연결됩니다. C. 중계 메시: 범위 밖 태블릿은 다른 태블릿을 거쳐 전달합니다](docs/images/fig_overview.png)

*A. 데이터 경로(1 명단 입력, 2 태블릿으로 명단 전송, 3 허브로 설문 전송, 4 일별 파일 내보내기).
B. 허브-스포크(기본). C. 중계 메시(대안). 파란색: 허브로 가는 설문, 주황 점선: 태블릿으로 가는
명단과 수신 확인, 점선 원: 허브의 블루투스 범위. 그림 속 글자는 영어입니다.*

## 구성 요소

- **JSON으로 정의하는 설문.** [`config/surveys/`](config/surveys)에 설문지마다
  파일 하나가 있으며, 문항, 응답 선택지, 언어, 채점 방식을 담고 있습니다.
  태블릿은 이 파일로 화면을 그리고, 허브는 채점하며, 내보내기 파일은 이 파일로
  라벨을 붙입니다. 설문을 추가하려면 파일 하나만 추가하면 됩니다.
- **두 가지 언어.** UI, 설문, 문서 전체가 영어와 한국어를 지원합니다. 다른
  언어는 각 파일에 키 하나만 추가하면 됩니다.
- **두 개의 앱.** `patient`(키오스크)와 `hub`(직원용 대시보드)이며, Kotlin과
  Jetpack Compose로 작성했습니다.
- **종단 간 암호화 전송**(AES-GCM). 키는 배포 환경마다 새로 생성됩니다.
- **선택 사항인 중계(릴레이) 메시.** 허브의 통신 범위 밖에 있는 태블릿은 다른
  태블릿을 거쳐 데이터를 전달합니다([docs/ko/MESH.md](docs/ko/MESH.md)).
- **하드웨어 없이 돌아가는 테스트.** 채점, 환자 명단 가져오기, 내보내기,
  블루투스 프로토콜, 다중 홉 메시 시나리오를 모두 노트북에서 실행할 수 있습니다.

예시 설문지 6종(소아 수면 및 두통)이 포함되어 있습니다. 2종은 문항 문구까지
포함합니다. 4종은 라이선스가 필요한 설문지이므로 구조와 공식 채점 방식만
포함하고, 원본을 구할 수 있는 링크를 달아 두었습니다.
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)를 참조하십시오.

## 화면

<img src="docs/images/fig_screens.png" width="520" alt="A. 환자 설문 화면. B. 의사 대시보드. C. 간호사 동기화 확인">

*A. 환자 설문 화면. B. 의사 대시보드. C. 간호사 동기화 확인. 논문에 소개한 진료실 배포본의
화면이며, 환자는 가상 인물이고 화면 글자는 논문용으로 영어로 번역했습니다.*

## 작동 방식

**처리 흐름.** 설문지마다 JSON 파일 하나가 모든 단계를 결정합니다.

1. **명단 입력.** 직원이 그날의 환자 명단(`.csv`/`.xlsx`)을 허브의 `imports/`
   폴더에 넣고 *명단 적용*을 누릅니다.
2. **명단 전송.** 허브가 암호화된 명단을 블루투스 저전력(BLE)으로 모든 환자용
   태블릿에 보냅니다.
3. **설문.** 환자가 자신의 ID를 입력하면, 태블릿이 `config/surveys/*.json`에서
   그 환자의 설문을 환자의 언어로 그려 보여 줍니다.
4. **먼저 저장.** 완료된 설문은 무선 전송 *전에* 고유한 거래 ID와 함께 태블릿에
   저장됩니다.
5. **수집.** 허브가 태블릿에서 설문을 가져와 각 설문을 한 번만 저장하고 수신
   확인(ACK)을 보냅니다. 그러면 태블릿은 자신의 사본을 삭제합니다.
6. **채점과 내보내기.** 허브는 각 설문을 공식 채점 규칙으로 채점하고, 환자별
   진행 상황을 대시보드에 보여 주며, 하루에 하나씩 통합 문서(원응답, 점수,
   코드북)를 만듭니다.
7. **보관과 취합(앱 밖, 직원 작업).** 직원은 매주 내보내기 폴더를 데스크톱 PC 등
   승인된 저장소로 복사해 하나의 데이터베이스 통합 문서로 취합한 뒤, 허브에서
   삭제합니다(허브의 사본도 함께 삭제됨). 논문에 기술한 외래에서는 간호사가 이
   작업을 수작업으로 합니다.

**블루투스.** 환자용 태블릿은 5바이트 비콘(ID, 플래그, 명단 버전, 메시용 경로
필드 2개)을 광고합니다. 허브는 비콘이 할 일이 있다고 알릴 때만, 한 번에 한
태블릿씩 연결합니다. 전송되는 모든 데이터는 배포마다 생성되는 키로 AES-256-GCM
암호화와 인증을 거치며, 블루투스 패킷 크기에 맞게 나뉘어 전송됩니다.

![허브-스포크: 허브가 범위 안의 환자용 태블릿에 하나씩 연결해 명단을 보내고, 암호화된 설문을 읽고, 수신 확인을 씁니다](docs/images/fig_ble_hub_spoke.png)

**중계 메시(선택).** 일부 태블릿이 허브의 범위 밖에 있으면 메시를 켭니다.
태블릿은 암호화된 설문을 다른 태블릿을 거쳐 허브 쪽으로 전달하고, 수신 확인과
명단은 바깥쪽으로 전달됩니다. 중계 태블릿은 원래의 암호화된 블롭을 그대로
전달하고 사본만 보관합니다. 환자가 사용한 태블릿은 허브의 수신 확인이 돌아온
뒤에만 응답을 삭제하므로, 중계 태블릿이 꺼져도 데이터는 사라지지 않습니다.
자세한 내용: [docs/ko/MESH.md](docs/ko/MESH.md).

![중계 메시: 허브 범위 밖의 태블릿이 홉 수에 따라 이웃을 거쳐 연결됩니다. 설문은 암호화된 블롭으로 안쪽으로, 수신 확인과 명단은 바깥쪽으로 흐릅니다](docs/images/fig_ble_mesh_relay.png)

**어떤 방식을 써야 하나요?** 블루투스 저전력(BLE)은 벽, 사람, 태블릿 기종에 따라
실내에서 대략 10~30 m까지 닿습니다. 계획은 **10 m** 기준으로 세우세요.

| 대기 공간 | 권장 방식 |
|---|---|
| 트인 방 하나이고, 모든 환자용 태블릿이 허브에서 약 10 m 이내에 있으며 서로 보이는 위치 (예: 허브를 가운데 두었을 때 가로세로 약 20 m 이하인 방) | **허브-스포크** (기본값) |
| 그보다 긴 방이거나, 허브에서 약 10 m보다 먼 태블릿이 있는 경우 | **중계 메시**. 먼 태블릿마다 약 10 m 이내에, 허브에 더 가까운 다른 태블릿이 있어야 합니다. |
| 태블릿이 여러 방에 나뉘어 있거나, 벽 뒤나 복도를 따라 놓인 경우 | **중계 메시**. 출입구나 모퉁이마다 태블릿을 하나씩 두세요. |

이 값은 출발점일 뿐 보장값이 아닙니다. 모든 태블릿을 최종 위치에 둔 상태에서
현장 확인을 하세요. 각 태블릿에서 테스트 설문을 작성하고, 1~2분 안에 허브
대시보드에 도착하는지 확인합니다.

더 보기: [docs/ko/ARCHITECTURE.md](docs/ko/ARCHITECTURE.md).

## 빠른 시작

[Android Studio](https://developer.android.com/studio)(또는 JDK 17 이상과
Android SDK)가 필요하고, 실제로 운용하려면 Android 12 이상 태블릿이 2대 이상
필요합니다.

```bash
git clone https://github.com/pedneuro-snubh/survey-hub.git
cd survey-hub

# 1. Run the tests (no tablets needed)
./gradlew :protocol:test :transport:test :core:testDebugUnitTest :hub:testDebugUnitTest

# 2. See the survey screens in your browser
python3 tools/preview.py      # open the printed URL

# 3. Build both apps
./gradlew :patient:assembleDebug :hub:assembleDebug
```

첫 빌드 때 배포 환경용 무작위 암호화 키가 담긴 `keys.properties`가 생성됩니다.
허브와 모든 환자 태블릿은 **같은 체크아웃에서** 빌드하고, 이 파일은 반드시
백업해 두십시오([docs/ko/SECURITY.md](docs/ko/SECURITY.md)).

이후 태블릿을 USB로 연결한 상태에서 다음을 진행합니다.

1. 앱 설치: `tools/install.sh hub`, 이어서 `tools/install.sh patient`.
2. 각 환자 태블릿에서 직원 PIN(`config/clinic.json`에서 바꾸기 전까지는
   `0000`)을 입력하고 태블릿 번호(1, 2, 3, …)를 선택합니다.
3. 허브에서 **⚙ 설정**(⚙ Settings)을 열고 **작업 폴더 선택**(Choose work
   folder)을 누릅니다. 허브는 그 안의 `imports/`와 `exports/`를 사용합니다.
4. 환자 명단(로스터)을 `imports/`에 복사합니다. 시험 운용이라면 합성 명단을
   만드십시오: `python3 tools/make_synthetic_roster.py --out examples/`
   ([예시](examples/2025-01-06_roster.csv)).
5. 허브에서 **명단 적용**(Apply roster)을 누릅니다. 1분 정도면 모든 태블릿에
   명단이 전달됩니다. 태블릿에 환자 번호를 입력하고 설문을 작성한 뒤 허브
   대시보드가 초록색으로 바뀌는지 확인하십시오.

## 내 환경에 맞추기

| 하고 싶은 일 | 변경할 곳 | 안내서 |
|---|---|---|
| 직접 만든 설문지 사용 | `config/surveys/<CODE>.json` 추가 | [ADDING_A_SURVEY](docs/ko/ADDING_A_SURVEY.md) |
| 환자 유형별로 설문 묶기 | `config/survey-sets.json` | [CONFIGURATION](docs/ko/CONFIGURATION.md) |
| EMR의 명단 열 이름에 맞추기 | `config/clinic.json`의 `roster` | [CONFIGURATION](docs/ko/CONFIGURATION.md) |
| 태블릿 수, PIN, 언어 변경 | `config/clinic.json` | [CONFIGURATION](docs/ko/CONFIGURATION.md) |
| 다른 태블릿 사용 | | [DEVICES](docs/ko/DEVICES.md) |
| 더 넓은 공간 지원 | `config/clinic.json`의 `mesh` | [MESH](docs/ko/MESH.md) |
| 코드 구조 이해 | | [ARCHITECTURE](docs/ko/ARCHITECTURE.md) |

`config/` 아래의 모든 내용은 빌드할 때 두 앱에 함께 패키징되므로, 변경한 뒤에는
다시 빌드하고 다시 설치해야 합니다.

## 저장소 구조

```
config/       surveys, survey sets, clinic settings (shared by both apps)
protocol/     wire messages, encryption, chunking (pure Kotlin)
transport/    Bluetooth LE + in-memory loopback, relay mesh
core/         survey model and scoring, roster import, export, database
patient/      kiosk app: login, survey WebView, Bluetooth peripheral
hub/          staff app: dashboard, roster import, export, Bluetooth central
tools/        browser preview, synthetic roster, installer, checks
examples/     synthetic roster (made-up patients only)
docs/         guides (English; Korean in docs/ko/)
```

## 데이터 보호

응답은 먼저 태블릿에 저장되고, 암호화되어 전송되며, **허브가 수신을 확인하면
태블릿에서 삭제됩니다**. 허브는 해당 날짜의 내보내기 폴더를 삭제할 때까지
응답을 보관하며, 폴더를 삭제하면 허브에서도 그 데이터가 삭제됩니다. 점수는
허브에서만 계산하고 표시하며, 환자에게는 절대 보여 주지 않습니다. 이슈와 풀
리퀘스트에는 합성 데이터만 사용하십시오. 자세한 내용은
[docs/ko/SECURITY.md](docs/ko/SECURITY.md)에 있습니다. 이 소프트웨어는 인증받은
의료기기가 아니며, 기관별 승인(IRB, 개인정보 보호, 설문지 라이선스)은 사용자가
책임져야 합니다.

## 라이선스

코드: [MIT](LICENSE). 설문지 문구의 권리는 각 저작자에게 있습니다.
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)를 참조하십시오.
