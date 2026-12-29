# Pre-change team documents

Captured in the assigned checkout at [7ef06d0f6](https://github.com/the-grognard-codes/moles-under-the-pitch/tree/7ef06d0f6e0bf5c45cb2d65de43e5b735174baa4)
for [#827](https://github.com/the-grognard-codes/moles-under-the-pitch/issues/827).
A temporary JUnit method in CompactMatchSnapshotTest ran before any production
source edits. These are synthetic UTF-8 writer outputs without trailing newlines.
Keep the bytes fixed. Candidate tests only read them.

| File | Owner | Draft |
| --- | --- | --- |
| format-1-home.json | local home | unnamed, no extensions |
| format-1-away.json | local away | unnamed, no extensions |
| format-2.json | account | unnamed, migration required |
| format-3.json | account | named, no colors, writer supplies default formations |
| format-4.json | account | named, red and white, Wide offense, empty defense |

For each row in order (index 0–4), use the owner and UUID in
SavedTeamCompatibilityTest.row, revision 7 and the original human catalog.
Use eleven linemen p1–p11 in slot order, p1 as captain, Block on p2,
two rerolls and no other resources. The named teams are Moles 3 and Moles 4,
with Player 1 through Player 11 wearing jerseys 11–21. Wide renames the
first default offense. Build a SavedTeamDocument with the original
TeamValidation.evaluateForSave and SavedTeamJson.evaluation, then write
SavedTeamJson.encode(document).toString(). The separate missing-formations
control removes that field in memory because the original named writer always
emitted it.

For preparation.json, reload format 4 and freeze the home role through
FrozenTeam. Use match 00000000-0000-4000-8000-000000000010, revision 1,
waiting for away, with request create and its source fingerprint. Write
MatchJson.storageText. Compare the whole home member independently of the
match ID assigned by the V2 service.

For opening.json.gz, use CompactMatchSnapshotTest.fixture("Human", "Orc", 103)
and the seededOpening helper with the original SetupSession. Gzip the UTF-8
result of commit(session, 0). The uninterrupted control chose heads, rolled
heads and offered receive. No production account, credential or match was used.

## SHA-256 at capture

```text
8b00028a947ffdfe370e2f44c07fd583a714ab7d31db59b75867a8d2b55ac264  format-1-away.json
a2e0e159e2bd531151c596b7168d2f47fdee40d91608084c77f865bac91e0337  format-1-home.json
4b76de165d504439030fd5edca6fbd42c297f951d7c6898134b85f30fdf3ec39  format-2.json
d2f34b344d55149cbc581eb838157446cd2a241d492467c065e7a03230fd6477  format-3.json
13729543311d1ede24b5ea6a47296b0b313423c2b8db314ff3917e4ef48f9972  format-4.json
19139fd751f42ffbc78bbf4745a844a1d6e420aaa6397a30208fcfd4abdd57c7  opening.json.gz
62c7f85587f65783de3cb6ed38b527a4ca324502b5c47746f8a29f9f6657dae4  preparation.json
```
