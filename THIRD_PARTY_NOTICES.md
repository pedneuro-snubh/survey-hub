# Third-party notices

The SurveyHub **code** is MIT-licensed (see [LICENSE](LICENSE)). The
questionnaires are not ours. This page lists what each survey file contains
and where to obtain the rest.

## Questionnaires

| Survey file | What is in this repo | Licence of the wording | Where to get it |
|---|---|---|---|
| `BISQ-R.json` | Full English wording, unofficial AI-assisted Korean translation, no scoring | © Pediatric Sleep Council. Free to use, but the copyright must be kept. **Not MIT.** | https://www.babysleep.com/bisq/ |
| `HA-DAYS.json` | Full wording (Korean original + our English translation) and scoring | MIT, released with this repo | This repo |
| `CSHQ.json` | Structure and official scoring only | © Judith A. Owens | Contact the developer; Korean K-CSHQ: contact its authors |
| `PDSS.json` | Structure and official scoring only | © the authors (Drake et al., 2003) | Appendix of the original paper (doi:10.1093/sleep/26.4.455); ask the authors before redistributing |
| `SDQ.json` | Structure and official scoring only | © Robert Goodman / Youthinmind | https://www.sdqinfo.org. Electronic use needs authorization from Youthinmind |
| `PED-MIDAS.json` | Structure and official scoring only | © Cincinnati Children's Hospital Medical Center | https://www.cincinnatichildrens.org/service/h/headache-center/pedmidas |

"Structure" means item ids, answer types, value codes and score rules,
without the questions or answer labels. Until you add the wording, the tablet
shows these items by number only. Once you hold a licence, paste the official
wording into the `text` and `label` fields (see
[docs/ADDING_A_SURVEY.md](docs/ADDING_A_SURVEY.md#licensed-instruments)), and
keep that copy out of any public fork. Each
file's `citation` and `license` fields give the full references.

### References

- **BISQ-R:** Mindell JA, Gould RA, Tikotzky L, Leichman ES, Walters RM.
  Norm-referenced scoring system for the Brief Infant Sleep Questionnaire –
  Revised (BISQ-R). *Sleep Med.* 2019;63:106-114. doi:10.1016/j.sleep.2019.05.010.
  Form: Sadeh A, Mindell JA, Tikotzky L. BISQ-R, version Jan 2020.
- **CSHQ:** Owens JA, Spirito A, McGuinn M. The Children's Sleep Habits
  Questionnaire (CSHQ): psychometric properties of a survey instrument for
  school-aged children. *Sleep.* 2000;23(8):1043-1051. doi:10.1093/sleep/23.8.1d.
  Korean: 이경숙, 박진아. 한국판 아동 수면습관척도(K-CSHQ)의 신뢰도 및 타당도 연구.
  재활심리연구. 2016;23(1):173-185.
- **PDSS:** Drake C, Nickel C, Burduvali E, Roth T, Jefferson C, Badia P. The
  Pediatric Daytime Sleepiness Scale (PDSS): sleep habits and school outcomes in
  middle-school children. *Sleep.* 2003;26(4):455-458. doi:10.1093/sleep/26.4.455.
  Korean use: Rhie S, Lee S, Chae KY. *Korean J Pediatr.* 2011;54(1):29-35.
  doi:10.3345/kjp.2011.54.1.29.
- **SDQ:** Goodman R. The Strengths and Difficulties Questionnaire: a research
  note. *J Child Psychol Psychiatry.* 1997;38(5):581-586.
  doi:10.1111/j.1469-7610.1997.tb01545.x. Korean: Ahn JS, Jun SK, Han JK, Noh KS,
  Goodman R. *J Korean Neuropsychiatr Assoc.* 2003;42(1):141-147.
- **PedMIDAS:** Hershey AD, Powers SW, Vockell AL, LeCates S, Kabbouche MA,
  Maynard MK. PedMIDAS: development of a questionnaire to assess disability of
  migraines in children. *Neurology.* 2001;57(11):2034-2039.
  doi:10.1212/WNL.57.11.2034.

There is no official Korean BISQ-R. The Korean wording in `BISQ-R.json` is an
**unofficial, AI-assisted translation** (Claude), checked against the study
site's working Korean version. It has not been validated; check it with a
native speaker, or replace it, before research use.

## Software

Built with Kotlin, AndroidX (Jetpack Compose, Room, WebKit) and
kotlinx.serialization, all under the Apache License 2.0. Gradle resolves them
at build time; none are vendored in this repository.
