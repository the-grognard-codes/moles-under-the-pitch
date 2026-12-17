"""Small JaCoCo fixtures for the rules coverage report."""
from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
import xml.etree.ElementTree as ET

import rules_coverage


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


if __name__ == "__main__":
    unittest.main()
