# 아키텍처

[English](../ARCHITECTURE.md)

## 모듈

```
protocol   pure Kotlin    wire messages (CBOR), AES-GCM, nonces, transaction ids, chunking
transport  Android lib    BLE peripheral/central, in-memory loopback, session logic, relay mesh
core       Android lib    survey model + scoring, roster import, xlsx export, Room database, config
patient    app            kiosk UI (Compose + WebView), BLE peripheral service
hub        app            dashboard, roster import, export, BLE central service
config/    data           surveys, survey sets, clinic settings (packaged into both apps)
```

의존성은 아래 방향으로만 향합니다: `patient`/`hub` → `core`, `transport` → `protocol`.
안드로이드 없이 테스트할 수 있는 것은 모두 그렇게 테스트합니다. `protocol`과
`transport`, `core`의 대부분은 일반 JVM 단위 테스트로 실행됩니다.

## 진료일 하루의 처음부터 끝까지

1. **명단 반입.** 직원이 그날의 명단을 `imports/`에 넣고 *명단 적용*을
   누릅니다. `RosterImport`가 이를 파싱하고(`core/roster/`), 허브는 명단을
   저장한 뒤 명단 버전을 올립니다.
2. **명단 배포.** 각 환자 태블릿은 5바이트 비콘을 광고합니다:
   `deviceId, flags, rosterVersion, hops, via`. 허브는 스캔하다가 자신의
   버전과 다른 버전을 발견하면 연결해서 봉인된(sealed) 명단을 기록합니다.
3. **설문.** 환자가 자신의 번호를 입력합니다. 태블릿은 그 환자의 설문 세트를
   찾고(`config/survey-sets.json`) WebView에서 `web/survey.html`을 엽니다.
   렌더러(`survey.js`)는 각 설문을 해당 JSON 파일로부터 그리고, 설문마다
   `{"lang":"ko","answers":{"1":"2",…}}`를 JavaScript 브리지(`KioskBridge`)를
   통해 돌려줍니다.
4. **먼저 저장.** 완료된 설문은 무선 통신이 일어나기 *전에* Room에 저장됩니다.
   고유한 11바이트 트랜잭션 ID(기기, 시각, 카운터)를 가진 `Submission`으로
   저장되며, 비콘의 *pending* 플래그가 켜집니다.
5. **수거.** 허브가 연결해서 대기 중인 제출물의 봉인된 묶음을 읽고, 각
   제출물을 한 번씩만 저장한 뒤(트랜잭션 ID로 중복 제거) 봉인된 확인(ack)을
   다시 기록합니다. 태블릿은 확인받은 행을 삭제합니다.
6. **채점과 표시.** 허브는 같은 JSON 파일을 이용해 `SurveyScoring`으로 채점하고
   환자별 상태를 표시합니다: 초록색(모든 설문 수신), 노란색(일부), 회색(없음).
7. **내보내기.** 새 데이터가 들어오고 몇 초 뒤 허브가
   `exports/<date>/surveyhub_<date>.xlsx`를 다시 씁니다(`ExportWorkbooks`, 순수
   Kotlin xlsx 작성기).
8. **보관(직원).** 직원이 내보내기 폴더를 승인된 저장소로 복사하고(보통 매주),
   하나의 데이터베이스 통합 문서로 취합합니다. 이 단계는 앱 밖에서 이뤄집니다.
9. **삭제.** 그 폴더를 삭제하면 해당 날짜의 데이터가 허브에서 삭제됩니다.

## 블루투스 세션

환자 태블릿은 세 개의 특성(characteristic)을 가진 GATT **서버**(주변기기,
peripheral)입니다.

| 특성 | 방향 | 내용 |
|---|---|---|
| `ROSTER` | 허브 → 태블릿 (쓰기) | 봉인된 `Roster` |
| `SUBMISSION` | 태블릿 → 허브 (읽기, 여러 프레임) | 봉인된 블롭들의 CBOR `SubmissionBundle` |
| `ACK` | 허브 → 태블릿 (쓰기) | 봉인된 `Ack(txnIds)` |

블루투스 패킷 하나보다 큰 값은 `Chunking`이 번호 붙은 프레임으로 나누고 다시
조립합니다. 프레임 하나가 유실되면 전송은 조용히 넘어가지 않고 분명하게
실패합니다. 태블릿은 수거 한 번마다 대기 중인 묶음을 **한 번만** 봉인하고,
모든 프레임을 그 한 번의 봉인 결과에서 제공합니다(`SubmissionFrameCache`).
서로 다른 두 번의 봉인에서 나온 프레임은 인증을 통과하지 못하기 때문입니다.

허브는 한 번에 세션 하나만 실행합니다(`HubBleController`): 처리할 작업이 있는
비콘이 보일 때까지 스캔하고, 스캔을 멈추고, 연결하고, 전송/수거/확인을 거쳐
연결을 끊고, 짧게 쉬었다가 반복합니다. 모든 세션에는 엄격한 제한 시간이 있어서
태블릿 하나가 멈춰도 나머지를 막지 못합니다. "처리할 작업이 있는지"를 판단하는
정책은 단위 테스트가 딸린 일반 Kotlin 코드(`SessionPolicy.kt`)입니다.

[중계 메시](MESH.md)를 켜면 모든 환자 태블릿도 이 루프의 작은 버전을 실행하여
허브에서 더 먼 태블릿의 데이터를 수거합니다.

## 설문 파일이 곧 계약입니다

`SurveyDefinition`(Kotlin)과 `survey.js`는 같은 JSON을 읽습니다. 이 파일 하나가
다음을 결정합니다.

- 태블릿에 무엇을 보여 줄지(문항, 선택지, 언어, 유효성 검사),
- 허브가 어떻게 채점할지(`scores`, `reverse`, `constraints`),
- 어떻게 라벨을 붙이고 내보낼지(`export`, 선택지 라벨, Codebook).

`SurveyRegistry.load`는 시작할 때와 단위 테스트에서 모든 파일을 검증합니다.
그래서 오타가 있으면 진료일 아침이 아니라 빌드 테스트 단계에서 실패합니다.

## 데이터베이스

두 앱은 같은 Room 스키마(`core/db/`)를 사용하며, 각자 필요한 테이블만 씁니다.

| 테이블 | 환자 태블릿 | 허브 |
|---|---|---|
| `submissions` | 대기 중인 응답(확인 시 삭제) | 수신한 모든 응답 |
| `roster_patients`, `roster_meta` | 현재 명단 + 버전 | 현재 명단 + 버전 |
| `nonce_counter` | AES-GCM 논스 카운터 | AES-GCM 논스 카운터 |
| `relay_*` | 메시 전용: 중계한 블롭, 전달한 확인, 전달한 명단 | 사용 안 함 |

스키마가 바뀌면 데이터베이스가 초기화됩니다(`fallbackToDestructiveMigration`).
다시 수집할 수 없는 데이터를 보관하기 전에 실제 Room 마이그레이션을 추가하십시오.

## 테스트

| 계층 | 위치 | 실행 환경 |
|---|---|---|
| 채점, 설정 검증, 명단, 내보내기, 대시보드 | `core/src/test` | JVM |
| 전송 형식, 암호화, 청킹, 트랜잭션 ID | `protocol/src/test` | JVM |
| 세션 정책, 루프백 핸드셰이크, 메시 시뮬레이터 | `transport/src/test` | JVM |
| Room, WebView 브리지, Room을 포함한 허브↔태블릿 전체 세션 | `*/src/androidTest` | 기기 또는 에뮬레이터 |

```bash
./gradlew :protocol:test :transport:test :core:testDebugUnitTest :hub:testDebugUnitTest
./gradlew connectedDebugAndroidTest     # with a device or emulator attached
```

채점 테스트는 함께 제공되는 모든 설문지를 공개된 채점 규칙과 대조합니다(예:
CSHQ에 모두 1로 응답 → Owens et al., 2000의 하위 척도 값과 총점). 따라서 채점
엔진을 안심하고 수정할 수 있습니다.
