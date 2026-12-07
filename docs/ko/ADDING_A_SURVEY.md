# 설문 추가하기

[English](../ADDING_A_SURVEY.md)

설문 하나는 JSON 파일 하나, `config/surveys/<CODE>.json`입니다. 두 앱 모두 이
파일을 읽습니다. 환자 태블릿은 이 파일로 질문을 그리고, 허브는 이 파일로 채점,
라벨 지정, 내보내기를 합니다. Kotlin이나 JavaScript 코드는 전혀 작성하지 않아도
됩니다.

## 다섯 단계

1. 가장 비슷한 예시를 복사합니다. 예: `cp config/surveys/HA-DAYS.json config/surveys/MOOD.json`.
2. 파일을 수정합니다(형식은 아래 참조). `"code": "MOOD"`로 지정하며, 파일 이름은 코드와 같아야 합니다.
3. `config/survey-sets.json`의 세트 하나 이상에 `"MOOD"`를 추가합니다.
4. 확인합니다.
   ```bash
   python3 tools/check_surveys.py            # 1 second: JSON, codes, sets
   ./gradlew :core:testDebugUnitTest         # full validation + scoring tests
   python3 tools/preview.py                  # then open …/survey.html?surveys=MOOD
   ```
5. 두 앱을 다시 빌드하고 다시 설치합니다.

단위 테스트가 실패하면 메시지에 잘못된 파일과 문항이 표시됩니다.
예: `MOOD: item '7': unknown scale 'agree5'`.

## 최소 구성 파일

```json
{
  "schema": 1,
  "code": "MOOD",
  "version": "1.0",
  "title": { "en": "Mood check", "ko": "기분 점검" },
  "citation": ["Your reference here"],
  "scales": {
    "agree4": { "options": [
      { "value": "0", "label": { "en": "Not at all", "ko": "전혀 아니다" } },
      { "value": "1", "label": { "en": "A little",   "ko": "조금" } },
      { "value": "2", "label": { "en": "Quite a bit","ko": "꽤" } },
      { "value": "3", "label": { "en": "Very much",  "ko": "매우" } }
    ]}
  },
  "sections": [{ "id": "main", "items": [
    { "id": "1", "number": "1.", "type": "choice", "scale": "agree4",
      "text": { "en": "I felt cheerful.", "ko": "기분이 좋았다." }, "reverse": true },
    { "id": "2", "number": "2.", "type": "choice", "scale": "agree4",
      "text": { "en": "I felt worried.", "ko": "걱정이 되었다." } }
  ]}],
  "scores": [{ "key": "total", "label": { "en": "Total (0-6)", "ko": "총점 (0-6)" } }]
}
```

## 텍스트와 언어

모든 텍스트는 언어 코드를 문자열에 대응시키는 맵입니다:
`{"en": "Always", "ko": "항상"}`. 영어는 필수이고, 다른 언어는 선택 사항이며
없으면 영어로 대체됩니다. 언어를 추가하려면 각 맵과 `config/clinic.json`의
`languages`에 해당 언어 코드를 추가하십시오. 태블릿용 UI 문자열은
`patient/src/main/assets/web/i18n.js`에 추가합니다.

## 최상위 필드

| 필드 | 의미 |
|---|---|
| `schema` | 형식 버전, `1`. |
| `code` | 페이로드, 내보내기, 설문 세트에서 쓰는 짧은 고유 ID. |
| `version` | 자유 텍스트. 예: 양식 버전이나 번역 날짜. |
| `title`, `instructions` | 설문 맨 위에 표시됩니다. |
| `citation` | 참고문헌 목록. 필수. |
| `license` | `textIncluded`, `note`, `url`. [라이선스가 필요한 설문지](#라이선스가-필요한-설문지) 참조. |
| `scales` | 여러 문항이 공유하는, 이름이 붙은 응답 척도. |
| `sections` | 문항 그룹. 각각 `id`, 선택 사항인 `title`, `items`를 가집니다. |
| `constraints` | 문항 간 제한(아래 참조). |
| `scores` | 허브에서 계산하는 점수(아래 참조). |

## 문항

| `type` | 환자에게 보이는 것 | 저장되는 값 |
|---|---|---|
| `choice` | 하나만 고르는 버튼 | 선택지의 `value` |
| `multi` | 체크박스(`maxSelect`는 선택 사항) | 쉼표로 연결한 값: `"1,5,12"` |
| `number` | 숫자 입력란(`min`, `max`, `unit`) | `"7"` |
| `time` | 시각 | `"21:30"` |
| `duration` | 시간 + 분 | 총 분: `"570"` |
| `text` | 자유 텍스트 | 입력한 텍스트 |
| `note` | 제목 또는 설명 | 없음 |

기타 문항 필드:

- `id`: 응답 키이며 파일 안에서 고유해야 합니다. 단순한 문자열을 쓰십시오("1", "2a", "Q14").
- `number`: 텍스트 앞에 표시되는 라벨. 예: `"3."`.
- `scale` 또는 `options`: 응답 선택지. 문항에 지정한 `options`가 `scale`보다 우선합니다.
- `reverse: true`: 역채점(`min + max − value`). 숫자 값을 가진 choice 문항에만 쓸 수 있습니다.
- `required`: 기본값 `true`. 응답하기 전에는 태블릿이 다음으로 넘어가지 않습니다.
- `noneOption`: 숫자나 텍스트 입력란 옆에 "통증 없음" 같은 체크박스를 추가합니다. 체크하면 그 `value`가 저장됩니다.
- `export`: 스프레드시트의 열 머리글(기본값 `<CODE>_<id>`).

선택지의 `value`는 전송 시에는 문자열이지만, 채점하는 문항이라면 숫자여야
합니다. 분석에 쓰는 것은 이 값이며, 라벨은 화면 표시와 코드북에만 쓰입니다.

## 점수

```json
"scores": [
  { "key": "total", "method": "sum" },
  { "key": "anxiety", "label": {"en": "Anxiety"}, "method": "mean", "items": ["2", "5", "9"] },
  { "key": "MHD", "method": "value", "items": ["1"], "export": "HA_MHD" }
]
```

- `method`: `sum`(기본값), `mean`, `value`(한 문항의 응답을 그대로 사용).
- `items`: 문항 ID 목록. `["*"]`(기본값)는 모든 choice 문항과 number 문항을 뜻합니다.
- 역채점은 합산 전에 적용됩니다.
- 응답하지 않은 문항은 건너뜁니다. 응답한 문항이 **하나도** 없는 점수는 0이 아니라
  빈칸으로 남기므로, "응답 안 함"이 "증상 없음"과 혼동되는 일이 없습니다.
- 한 문항이 여러 점수에 속할 수 있습니다. 허브 대시보드의 대표 점수는 키가
  `total`로 시작하는 첫 번째 점수입니다.

점수는 허브 대시보드와 내보내기 파일에 나타납니다. 환자에게는 절대 표시되지
않습니다.

## 제약 조건

```json
"constraints": [
  { "id": "school", "items": ["1", "2", "3"], "maxSum": 90,
    "label": { "en": "Items 1-3 together cannot exceed 90 days" } }
]
```

합계가 `maxSum`을 넘으면 태블릿은 라벨을 표시하고 다음으로 진행하지 않습니다.

## 설문 세트

`config/survey-sets.json`은 환자가 받을 설문을 순서대로 나열합니다. 명단의
`survey_set` 열에 세트 이름을 적습니다.

```json
{ "sets": [
  { "id": "adult-mood", "label": {"en": "Adult, mood"}, "surveys": ["MOOD", "HA-DAYS"] }
]}
```

## 라이선스가 필요한 설문지

타당도가 검증된 설문지 중 상당수는 저작권이 있습니다. 이 저장소는 그중 4종
(CSHQ, PDSS, SDQ, PedMIDAS)을 `"textIncluded": false`로 제공합니다. 구조, 값
코드, 공식 채점 방식은 들어 있지만 문항 문구는 없으며, 태블릿은 해당 문항을
번호로만 표시합니다. `license.url`에 양식을 구할 수 있는 곳이 적혀 있습니다.
[THIRD_PARTY_NOTICES.md](../../THIRD_PARTY_NOTICES.md)를 참조하십시오.

사용 허가를 받은 뒤에는 다음을 진행합니다.

1. 각 문항의 `text`와 각 선택지의 `label`을 채웁니다(보유한 모든 언어).
2. `"textIncluded": true`로 설정합니다.
3. `SurveyConfigTest.licensed_instruments_ship_no_item_text`
   (`core/src/test/…/survey/SurveyConfigTest.kt`)의 목록에서 해당 코드를
   제거합니다. 이 테스트는 라이선스가 있는 문구가 실수로 공개 포크에 푸시되는
   것을 막기 위해 존재합니다. 라이선스가 있는 사본은 비공개 저장소에 보관하십시오.

## 설문 내보내기 방식

날짜별 워크북(`exports/<date>/surveyhub_<date>.xlsx`)에는 다음이 들어 있습니다.

- **Sessions**: 환자 방문 한 건당 한 행.
- **설문마다 시트 하나**: 문항마다 한 열, 원래 값 그대로.
- **Scores**: 환자별 모든 점수.
- **Codebook**: 모든 열, 해당 문항 텍스트, 값 라벨.
