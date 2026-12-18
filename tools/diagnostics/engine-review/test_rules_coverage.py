"""Check the rules coverage selectors and JaCoCo aggregation."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import xml.etree.ElementTree as ET

import rules_coverage


class RulesSelectorTest(unittest.TestCase):
    server = Path(__file__).resolve().parents[3] / "ffb-server/src"
    sources = server / "main/java/com/fumbbl/ffb/server"

    def test_every_unmeasured_step_source_is_explicit(self):
        # The dispatch registry cannot tell us about helpers or deferred commands.
        excluded = {
            "step": """
                AbstractStep AbstractStepWithReRoll DeferredCommand DeferredCommandId DeferredReRoll
                HasIdForSingleUseReRoll IStackModifier IStep IStepLabel KickoffAdjustmentBudget
                StepAction StepCommandStatus StepException StepFactory StepId StepParameter
                StepParameterKey StepParameterSet StepResult StepStack UtilServerSteps
            """,
            "step/action/block": "StepDropFallingPlayers",
            "step/action/pass": "StepHandOver",
            "step/bb2025": "SingleReRollUseState StepStateMultipleRolls",
            "step/bb2025/shared": "StallingExtension",
            "step/bb2025/command": """
                AnimalSavageryCancelActionCommand AnimalSavageryControlCommand DropPlayerCommand
                DropPlayerFromBombCommand HitPlayerTurnOverCommand RightStuffCommand StandingUpCommand
            """,
            "step/generator": """
                AutoGazeZoat BalefulHex BlackInk BlitzBlock BlitzMove Block CarriedPlayerScatter
                CatchOfTheDay EndGame EndPlayerAction EndTurn Foul FuriousOutburst IllCarryYou
                KickTeamMate Kickoff LookIntoMyEyes Move Pass PileDriver Punt QuickBite RaidingParty
                ScatterPlayer Select SelectBlitzTarget SelectGazeTarget Sequence SequenceGenerator
                SpecialEffect StartGame ThenIStartedBlastin ThrowKeg ThrowTeamMate Treacherous
            """,
            "step/generator/bb2025": """
                AutoGazeZoat BalefulHex BlackInk CarriedPlayerScatter CatchOfTheDay FuriousOutburst
                IllCarryYou LookIntoMyEyes QuickBite RaidingParty ScatterPlayer SpecialEffect
                StartGame ThenIStartedBlastin ThrowARock ThrowKeg Treacherous
            """,
        }
        expected = {f"{folder}/{name}.java" for folder, names in excluded.items() for name in names.split()}
        self.assertEqual(expected, {path for path in rules_coverage.unmeasured_sources() if path.startswith("step/")})

    def test_server_helpers_match_the_reported_scope(self):
        excluded = set(rules_coverage.unmeasured_sources())
        files = {file.relative_to(self.sources).as_posix() for file in self.sources.rglob("*.java")}
        selected = files - excluded
        self.assertLessEqual(excluded, files)
        self.assertEqual(335, len(selected))
        self.assertEqual(388, len(excluded))
        self.assertIn("DiceInterpreter.java", excluded)
        self.assertEqual(
            {"util/UtilServerInjury.java", "util/UtilServerInducementUse.java"},
            {path for path in selected if path.startswith("util/")},
        )
        self.assertEqual(21, sum(path.startswith("util/") for path in excluded))
        self.assertEqual(47, sum(path.startswith("skillbehaviour/bb2025/") for path in excluded))

    def test_selected_steps_match_the_bb2025_registry(self):
        registry = self.server / "test/resources/bb2025-registrations.txt"
        registered = {
            row.split("|")[2].removeprefix("com.fumbbl.ffb.server.").replace(".", "/") + ".java"
            for row in registry.read_text(encoding="utf-8").splitlines() if row.startswith("step|")
        }
        steps = (file.relative_to(self.sources).as_posix() for file in (self.sources / "step").rglob("Step*.java"))
        self.assertEqual(registered, {path for path in steps if rules_coverage.area(path, 1)})

    def test_shared_steps_and_skill_hooks_have_the_reported_areas(self):
        for path, expected in (
            ("step/bb2025/shared/StepDropFallingPlayers.java", "Blocks"),
            ("step/bb2025/shared/StepSteadyFooting.java", "Movement"),
            ("step/bb2025/shared/StepHandleDropPlayerContext.java", "Injury"),
            ("step/bb2025/shared/StepPlaceBall.java", "Passes"),
            ("step/bb2025/pass/StepHandOver.java", "Passes"),
            ("step/bb2025/StepFoulAppearance.java", "Blocks"),
            ("skillbehaviour/bb2025/FoulAppearanceBehaviour.java", "Blocks"),
            ("skillbehaviour/bb2025/AnimalSavageryBehaviour.java", "Activation"),
            ("skillbehaviour/bb2025/BloodLustBehaviour.java", "Activation"),
            ("skillbehaviour/bb2025/BoneHeadBehaviour.java", "Activation"),
            ("skillbehaviour/bb2025/ReallyStupidBehaviour.java", "Activation"),
            ("skillbehaviour/bb2025/TakeRootBehaviour.java", "Activation"),
            ("skillbehaviour/bb2025/UnchannelledFuryBehaviour.java", "Activation"),
        ):
            self.assertEqual(expected, rules_coverage.area(path, 1), path)

    def test_routine_end_turn_helpers_are_separate_from_drive_cleanup(self):
        for line in (524, 767, 788, 962, 994):
            self.assertEqual("Turn", rules_coverage.area("step/bb2025/StepEndTurn.java", line), line)
        for line in (731, 790, 921, 996):
            self.assertEqual("Drive", rules_coverage.area("step/bb2025/StepEndTurn.java", line), line)


class RulesCoverageTest(unittest.TestCase):
    def setUp(self):
        scratch = TemporaryDirectory()
        self.addCleanup(scratch.cleanup)
        self.directory = Path(scratch.name)

    def report(self, name, sessions, covered):
        root = ET.Element("report")
        for session in sessions:
            ET.SubElement(root, "sessioninfo", id=session)
        server = "com/fumbbl/ffb/server"
        package = ET.SubElement(root, "package", name=server)
        injury = ET.SubElement(package, "sourcefile", name="InjuryResult.java")
        ET.SubElement(injury, "line", nr="171", ci="1", cb=str(covered), mb=str(4 - covered))
        package = ET.SubElement(root, "package", name=server + "/step/bb2025")
        for path in ("move/StepMove", "move/StepHypnoticGaze", "block/StepPushback", "pass/StepPass",
                     "foul/StepFoul", "kickoff/StepSetup", "start/StepPettyCash", "shared/StepInitActivation"):
            folder, file = path.split("/")
            group = ET.SubElement(root, "package", name=server + "/step/bb2025/" + folder)
            source = ET.SubElement(group, "sourcefile", name=file + ".java")
            ET.SubElement(source, "line", nr="10", ci="0", cb="0", mb="0")
        end = ET.SubElement(package, "sourcefile", name="StepEndTurn.java")
        for line in ("346", "397", "508"):
            ET.SubElement(end, "line", nr=line, ci="1", cb="0", mb="0")
        ET.ElementTree(root).write(self.directory / f"{name}.xml")

    def measure(self, seeds):
        tests = ["common", "server", "state"]
        for name in ("server", "state", "43", "44", "45"):
            self.report(name, [name], 1)
        self.report("tests", tests, 1)
        self.report("seeds", seeds, 1)
        self.report("union", tests + seeds, 2)
        output = StringIO()
        with redirect_stdout(output):
            rules_coverage.main(self.directory)
        return output.getvalue()

    def test_overlapping_lines_can_add_a_branch_without_adding_a_line(self):
        table = self.measure(["43", "44", "45"])
        self.assertIn("| Injury | 1/4 |" + " 1/1 |" * 7 + " 0/1 | 0/2 |", table)
        self.assertIn("| Movement | 1/0 |", table)
        self.assertIn("| Special | 1/0 |", table)
        for area in ("Turn", "Drive", "Match"):
            self.assertIn(f"| {area} | 1/0 |", table)

    def test_missing_match_does_not_look_like_unreached_code(self):
        with self.assertRaisesRegex(ValueError, "three match runs"):
            self.measure(["43", "44"])

    def test_shared_armour_check_does_not_increase_server_coverage(self):
        self.report("seeds", ["43", "44", "45"], 1)
        path = self.directory / "seeds.xml"
        sessions, server_lines = rules_coverage.read(path)
        self.assertIn(("Injury", "InjuryResult.java", 171), server_lines)

        report = ET.parse(path)
        package = ET.SubElement(report.getroot(), "package", name="com/fumbbl/ffb/mechanics/bb2025")
        source = ET.SubElement(package, "sourcefile", name="StatsMechanic.java")
        ET.SubElement(source, "line", nr="24", ci="9", cb="1", mb="1")
        report.write(path)
        self.assertEqual((sessions, server_lines), rules_coverage.read(path))


if __name__ == "__main__":
    unittest.main()
