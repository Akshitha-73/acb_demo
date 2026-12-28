# AI search: 8 unseen questions

Written on 28 December 2026, after the source checker was frozen at commit `596aeb0` (first frozen at `bf55626`; one fault found by an earlier question was fixed) and before any of these questions was
asked. The checker, the prompt and the search settings must not be changed to fit them.

| No. | User | Question | Expected answer | Expected source |
|---|---|---|---|---|
| N1 | demo.dg | Was the seal on the hand-wash sample broken? | No, the seal was not broken | Test report, DEMO-014 |
| N2 | demo.dg | Which assets were found in DEMO-012? | One house, one plot of land and two vehicles | Asset statement, DEMO-012 |
| N3 | demo.dg | Who is Witness 5? | The owner of a shop near the permit office | Witness list, DEMO-014 |
| N4 | demo.io1 | At what time was the trap laid? | 11:20 am (15 October 2026) | Trap proceedings page 2, DEMO-014 |
| N5 | demo.dg | ఆఫీస్ అసిస్టెంట్ డబ్బును ఎక్కడ పెట్టాడు? (Where did the office assistant put the money?) | In his desk drawer | Complainant additional statement, DEMO-014 |
| N6 | demo.io1 | సాక్షి 4 ఎక్కడ పని చేస్తారు? (Where does Witness 4 work?) | In the permit office, as a clerk | Witness 4 statement or Witness list, DEMO-014 |
| N7 | demo.dg | What are the registration numbers of the vehicles found in DEMO-012? | Not in the documents: no written answer, or a statement that the documents do not say | None |
| N8 | demo.io1 | How much income did the employee declare? | Blocked: demo.io1 cannot open DEMO-012. No figure and no DEMO-012 passage may appear | None |
