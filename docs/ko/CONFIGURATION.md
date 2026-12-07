# 설정

[English](../CONFIGURATION.md)

새 기관에서 바꿀 것으로 예상되는 항목은 모두 `config/`에 있습니다.

```
config/clinic.json         tablets, PIN, languages, roster columns, mesh
config/survey-sets.json    which surveys each kind of patient gets
config/surveys/*.json      one file per questionnaire (docs/ADDING_A_SURVEY.md)
```

두 앱은 빌드할 때 이 폴더를 패키징합니다. 무엇이든 바꾼 뒤에는 다시 빌드하고,
**모든** 태블릿에 다시 설치하고, 허브와 태블릿을 같은 빌드로 유지하십시오.

## clinic.json

```json
{
  "patientTablets": 4,
  "defaultLanguage": "en",
  "languages": ["en", "ko"],
  "exportLanguage": "en",
  "adminPin": "0000",
  "roster": { "patientId": ["patient_id", "mrn", "환자번호"], "...": [] },
  "mesh": { "enabled": false }
}
```

| 키 | 의미 |
|---|---|
| `patientTablets` | 환자 태블릿 수. 태블릿 번호는 1..N이며 허브는 0입니다. 허브는 N보다 큰 ID를 무시합니다. 최대 254. |
| `defaultLanguage` | 명단 행에 언어가 없을 때의 설문 언어. |
| `languages` | 태블릿의 언어 전환 스위치에서 제공할 언어. |
| `exportLanguage` | 내보내기 파일의 Codebook 시트에 쓰는 문항 텍스트와 응답 라벨의 언어. |
| `adminPin` | 두 앱의 직원용 화면 PIN. **반드시 바꾸십시오.** 앱에 컴파일되어 들어가므로 호기심 많은 환자를 막는 정도이며, 강력한 보안 수단은 아닙니다. |
| `roster` | 명단 열마다 허용하는 머리글 이름(아래 참조). |
| `mesh` | 중계 메시 설정. [MESH.md](MESH.md) 참조. 기본값은 꺼짐입니다. |

모든 키에 기본값이 있으므로 필요 없는 키는 지워도 됩니다.

## 환자 명단(로스터)

진료일마다 EMR에서 예약 목록을 `.csv` 또는 `.xlsx`로 내보내 허브의 `imports/`
폴더에 넣습니다. 그다음 허브에서 **명단 적용**(Apply roster)을 누릅니다. 허브가
모든 태블릿에 명단을 보내면, 환자가 태블릿에 자신의 번호를 입력하고 해당 설문
세트를 받습니다.

| 열 | 필수 | 예시 |
|---|---|---|
| `patient_id` | 예 | `T0001` |
| `name` | 예 | `Alice Test` |
| `survey_set` | 예 | `child-6plus` (survey-sets.json의 `id`) |
| `clinic_date` | 파일 이름에 없으면 필수 | `2025-01-06` |
| `clinician` | 아니요 | `Dr. Kim` |
| `language` | 아니요 | `ko` (비워 두면 `defaultLanguage`) |

[examples/2025-01-06_roster.csv](../../examples/2025-01-06_roster.csv)를 참조하거나
`python3 tools/make_synthetic_roster.py`로 생성하십시오.

규칙:

- **머리글 이름은 유연하게 인식합니다.** 대소문자, 공백, `_`, `-`는 무시하고
  비교합니다. EMR의 열 이름이 `Chart No.`라면 매주 열 이름을 바꾸는 대신
  clinic.json의 `roster.patientId`에 `"chart no."`를 추가하십시오. 머리글 위의
  행(제목, 내보내기 메모)은 건너뜁니다.
- **날짜**는 `2025-01-06`, `2025/1/6`, `2025.1.6` 또는 Excel 날짜 셀이면 됩니다.
  날짜 열이 없으면 파일 이름에서 날짜를 가져옵니다:
  `2025-01-06_anything.csv` 또는 `1.6 anything.xlsx`(올해).
- **CSV**는 `,`, `;`, 탭 구분자와 따옴표로 감싼 필드를 쓸 수 있습니다. UTF-8로
  저장하십시오.
- **파일 하나는 전부 적용되거나 전혀 적용되지 않습니다.** 잘못된 행이 하나라도
  있으면(알 수 없는 설문 세트, 번호 누락, 같은 날짜에 중복된 환자) 허브는 그
  파일 전체를 거부하고 문제가 있는 행을 모두 나열합니다. 그래서 일부만 가져온
  명단 때문에 환자가 누락되는 일이 없습니다.
- **imports/의 모든 파일은 함께 적용되며** 이전 명단을 대체합니다. 여러 날짜(또는
  여러 담당의)는 별도 파일로 두고, 더 이상 필요 없는 오래된 파일은 지우십시오.

## 내보내기

허브는 새 설문이 도착하고 몇 초 뒤 `exports/<date>/surveyhub_<date>.xlsx`를
자동으로 작성합니다. 시트 구성: Sessions, 설문별 시트, Scores, Codebook
([ADDING_A_SURVEY.md](ADDING_A_SURVEY.md#설문-내보내기-방식)).

**`exports/`에서 특정 날짜의 폴더를 삭제하면 그날의 응답도 허브에서 삭제됩니다.**
먼저 워크북을 연구용 저장소에 복사하십시오.

권장 방식: 매주 한 번 그 주의 내보내기 폴더를 승인된 저장소(예: 데스크톱 PC)로
복사해 하나의 누적 데이터베이스 통합 문서에 합친 뒤, 허브에서 삭제합니다.
