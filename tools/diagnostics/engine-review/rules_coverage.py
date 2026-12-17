"""Summarize JaCoCo XML for #786. See docs/specs/engine-rules-coverage.md.

The source paths and StepEndTurn ranges describe 8edb18cf5. Recheck them
before using this map against changed code.
"""
from collections import Counter, defaultdict
from pathlib import Path
import sys
import xml.etree.ElementTree as ET


# Relative to com/fumbbl/ffb/server. Match the first prefix, including directory
# separators or .java where the selection should be exact.
AREAS = {
    "Activation": (
        "step/bb2025/shared/StepInitActivation", "step/bb2025/shared/StepInitSelecting",
        "step/bb2025/shared/StepEndSelecting", "step/bb2025/shared/StepAnimalSavagery",
        "step/bb2025/shared/StepTakeRoot", "step/bb2025/shared/StepBloodLust",
        "step/bb2025/shared/StepInitFeeding", "step/bb2025/shared/StepEndFeeding",
        "step/bb2025/shared/StepSetDefender", "step/bb2025/StepPro.java",
        "step/bb2025/StepWisdomOfTheWhiteDwarf",
        "step/bb2025/StepUnchannelledFury", "step/bb2025/StepSelectBlitzTarget",
        "step/bb2025/blitz/", "step/action/common/", "step/action/select/",
        "step/generator/bb2025/ActivationSequenceBuilder", "step/generator/bb2025/Select",
        "skillbehaviour/bb2025/AnimalSavageryBehaviour", "skillbehaviour/bb2025/BloodLustBehaviour",
        "skillbehaviour/bb2025/BoneHeadBehaviour", "skillbehaviour/bb2025/ReallyStupidBehaviour",
        "skillbehaviour/bb2025/TakeRootBehaviour", "skillbehaviour/bb2025/UnchannelledFuryBehaviour",
    ),
    "Special": (
        "step/bb2025/StepAutoGazeZoat", "step/bb2025/StepBalefulHex", "step/bb2025/StepBlackInk",
        "step/bb2025/StepCatchOfTheDay", "step/bb2025/StepIllCarryYou", "step/bb2025/StepLookIntoMyEyes",
        "step/bb2025/StepQuickBite", "step/bb2025/StepRaidingParty", "step/bb2025/StepThenIStartedBlastin",
        "step/bb2025/StepThrowKeg", "step/bb2025/StepTreacherous",
        "step/bb2025/StepInitFuriousOutburst", "step/bb2025/StepFirstMoveFuriousOutburst",
        "step/bb2025/StepSecondMoveFuriousOutburst", "step/bb2025/StepEndFuriousOutburst",
        "step/bb2025/StepInitLookIntoMyEyes", "step/bb2025/StepEndThenIStartedBlastin",
        "step/bb2025/StepEndThrowKeg", "step/bb2025/StepPlaceCarriedPlayer",
        "step/generator/bb2025/Bomb", "step/generator/bb2025/ThrowTeamMate", "step/generator/bb2025/Punt",
        "step/bb2025/special/", "step/bb2025/ttm/", "step/bb2025/punt/",
        "step/action/ttm/", "step/action/ktm/", "step/action/pass/StepBombardier",
        "step/bb2025/move/StepHypnoticGaze", "step/bb2025/move/StepMoveBallAndChain",
        "step/bb2025/block/StepBlockBallAndChain", "step/bb2025/block/StepBlockChainsaw",
        "step/bb2025/block/StepBreatheFire", "step/bb2025/block/StepChomp",
        "step/bb2025/block/StepProjectileVomit", "step/action/block/StepStab",
    ),
    "Movement": ("step/bb2025/move/", "step/action/move/", "step/generator/bb2025/Move",
                 "step/generator/bb2025/BlitzMove", "step/StepResetToMove", "step/bb2025/shared/StepSteadyFooting"),
    "Injury": ("injury/", "InjuryResult.java", "util/UtilServerInjury",
               "step/bb2025/shared/StepHandleDropPlayerContext", "step/bb2025/shared/StepGettingEven",
               "step/bb2025/shared/StepApothecary", "step/bb2025/mutliblock/StepApothecaryMultiple"),
    "Blocks": ("step/bb2025/block/", "step/bb2025/multiblock/", "step/bb2025/mutliblock/",
               "step/bb2025/shared/StepDropFallingPlayers", "step/bb2025/StepFoulAppearance",
               "skillbehaviour/bb2025/FoulAppearanceBehaviour",
               "step/action/block/", "step/generator/bb2025/Block", "step/generator/bb2025/MultiBlock",
               "step/generator/bb2025/BlitzBlock"),
    "Passes": ("step/bb2025/pass/", "step/action/pass/", "step/generator/bb2025/Pass",
               "step/bb2025/shared/StepPlaceBall", "step/bb2025/shared/StepCatchScatterThrowIn"),
    "Fouls": ("step/bb2025/foul/", "step/action/foul/", "step/generator/bb2025/Foul",
              "step/generator/bb2025/PileDriver", "step/bb2025/StepDropActingPlayer"),
    "Kick-off": ("step/bb2025/kickoff/", "step/phase/kickoff/", "step/generator/bb2025/Kickoff",
                 "step/game/start/StepInitStartGame", "step/game/start/StepWeather", "step/bb2025/start/StepSpectators"),
    "Inducements": ("inducements/", "step/bb2025/inducements/", "step/phase/inducement/",
                    "step/bb2025/start/StepBuyInducements", "step/bb2025/start/StepMasterChef",
                    "step/bb2025/start/StepPettyCash", "step/bb2025/start/StepPrayers",
                    "step/game/start/UtilInducementSequence", "step/generator/common/",
                    "step/bb2025/StepPrayer", "step/bb2025/StepWizard", "util/UtilServerInducementUse"),
    "Turn": ("step/bb2025/StunnedPlayerRecovery", "step/EndTurnCommandValidator",
             "step/bb2025/shared/StepStallingPlayer", "step/bb2025/shared/StepForgoneStalling",
             "step/bb2025/shared/StepPickMeUp", "step/bb2025/shared/StepConsumeParameter",
             "step/StepGotoLabel", "step/StepNextStep",
             "step/generator/bb2025/EndTurn", "step/generator/bb2025/EndPlayerAction"),
    "Drive": (),
    "Match": ("step/bb2025/end/", "step/game/end/", "step/generator/bb2025/EndGame",
              "match/CompactRetainedConcession", "match/MatchResultJson"),
}


def area(path, line):
    # BB2025 dispatches the shared and pass implementations under step/bb2025.
    if path in ("step/action/block/StepDropFallingPlayers.java", "step/action/pass/StepHandOver.java"):
        return None
    if path == "step/bb2025/StepEndTurn.java":
        # Assign terminal decisions first. Turn owns the routine end report,
        # participation (767–788) and effect expiry (962–994) even on scoring turns.
        if 395 <= line <= 406 or 422 <= line <= 423 or 571 <= line <= 573:
            return "Match"
        if any(start <= line <= end for start, end in (
            (178, 260), (267, 275), (315, 340), (407, 433), (446, 513),
            (530, 565), (586, 766), (789, 961), (995, 1076),
        )):
            return "Drive"
        return "Turn"
    return next((name for name, prefixes in AREAS.items() if path.startswith(prefixes)), None)


def unmeasured_sources():
    """List exclusions from the source tree, including files with no JaCoCo lines."""
    server = Path(__file__).resolve().parents[3] / "ffb-server/src/main/java/com/fumbbl/ffb/server"
    if not server.is_dir():
        raise FileNotFoundError(server)
    paths = (file.relative_to(server).as_posix() for file in server.rglob("*.java"))
    # StepEndTurn is split by line, but every line belongs to an area.
    return sorted(path for path in paths if area(path, 1) is None)


def read(path):
    result = {}
    root = ET.parse(path).getroot()
    sessions = {(row.get("id"), row.get("start"), row.get("dump")) for row in root.findall("sessioninfo")}
    if not sessions:
        raise ValueError(f"No execution data in {path}")
    for package in root.iter("package"):
        name = package.get("name") + "/"
        if not name.startswith("com/fumbbl/ffb/server/"):
            continue
        for source in package.findall("sourcefile"):
            file = name.removeprefix("com/fumbbl/ffb/server/") + source.get("name")
            for row in source.findall("line"):
                line = int(row.get("nr"))
                group = area(file, line)
                if group:
                    result[group, file, line] = (
                        int(row.get("ci")) > 0, int(row.get("cb")), int(row.get("mb"))
                    )
    return sessions, result


def main(directory):
    # Use JaCoCo's probe unions. A max or sum of per-run counts could
    # miss complementary edges or count the same edge twice.
    groups = ("server", "state", "tests", "43", "44", "45", "seeds", "union")
    sessions, reports = {}, {}
    for name in groups:
        sessions[name], reports[name] = read(directory / f"{name}.xml")
    seed_sessions = sessions["43"] | sessions["44"] | sessions["45"]
    if (any(len(sessions[n]) != 1 for n in ("43", "44", "45"))
            or len(seed_sessions) != 3 or sessions["seeds"] != seed_sessions):
        raise ValueError("Seeds must combine the three match runs")
    native = sessions["server"] | sessions["state"]
    if sessions["server"] & sessions["state"] or not native < sessions["tests"]:
        raise ValueError("Tests must combine server, state and common")
    if sessions["seeds"] & sessions["tests"] or sessions["union"] != sessions["seeds"] | sessions["tests"]:
        raise ValueError("Expected a union of separate seed and test runs")
    tests = reports["tests"]
    if {key[0] for key in tests} != set(AREAS) or any(rows.keys() != tests.keys() for rows in reports.values()):
        raise ValueError("Empty or inconsistent source line inventory")

    totals = defaultdict(Counter)
    with (directory / "lines.tsv").open("w", encoding="utf-8") as detail:
        print("area", "source", "line", "branches", *groups, sep="\t", file=detail)
        for key in sorted(tests):
            group, file, line = key
            t = totals[group]
            hits = {name: rows[key] for name, rows in reports.items()}
            union_line, union_branches, missed = hits["union"]
            branches = union_branches + missed
            t["lines"] += 1
            t["branches"] += branches
            for name, (hit, covered, uncovered) in hits.items():
                if covered + uncovered != branches or hit > union_line or covered > union_branches:
                    raise ValueError(f"Inconsistent coverage for {key} in {name}")
                t[name] += hit
                t[name + "B"] += covered
            print(group, file, line, branches,
                  *(f"{int(hit)}/{covered}" for hit, covered, _ in hits.values()), sep="\t", file=detail)

    print("| Area | Total | Server | State | Tests | 43 | 44 | 45 | Seeds | Seeds only | Neither |")
    print("| --- |" + " ---: |" * 10)
    for group in AREAS:
        t = totals[group]
        pairs = [(t["lines"], t["branches"])]
        pairs += [(t[n], t[n + "B"]) for n in groups[:-1]]
        pairs += [(t["union"] - t["tests"], t["unionB"] - t["testsB"]),
                  (t["lines"] - t["union"], t["branches"] - t["unionB"])]
        print("|", group, "|", " | ".join(f"{lines}/{edges}" for lines, edges in pairs), "|")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit("Usage: python rules_coverage.py DIRECTORY_WITH_JACOCO_XML | --unmeasured")
    if sys.argv[1] == "--unmeasured":
        for path in unmeasured_sources():
            print(path)
    else:
        main(Path(sys.argv[1]))
