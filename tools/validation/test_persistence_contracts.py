import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import persistence_contracts as contracts


class PersistenceGateTest(unittest.TestCase):
    def test_rejects_extra_grants_before_provisioning(self):
        account = "`mutp_ci`@`localhost`"
        usage = "GRANT USAGE ON *.* TO " + account
        scoped = f"GRANT ALL PRIVILEGES ON `{contracts.SCOPED_GRANT}`.* TO {account}"
        contracts.verify_grants(usage + "\n" + scoped)
        for grants in (usage.replace("USAGE", "SELECT") + "\n" + scoped, usage + "\n" + scoped + "\n" + scoped,
                       usage + "\n" + scoped.replace(contracts.SCOPED_GRANT, "mutp_ci_%"), scoped + " WITH GRANT OPTION"):
            with self.assertRaises(ValueError):
                contracts.verify_grants(grants)

    def test_missing_password_prevents_connection(self):
        with patch.dict(os.environ, dict(MARIADB_HOST="127.0.0.1", MARIADB_PORT="3306", MARIADB_ADMIN_USER="mutp_ci"), clear=True):
            with patch.object(contracts, "query") as query, self.assertRaisesRegex(ValueError, "PASSWORD"):
                contracts.setup()
            query.assert_not_called()

    def test_missing_empty_skipped_failed_and_incomplete_reports_fail(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp, "report.xml")
            with self.assertRaises(FileNotFoundError):
                contracts.report(path, "Suite", [])
            xml = '<testsuite name="Suite" tests="1" errors="0" failures="0" skipped="0"><testcase classname="Suite" name="check"/></testsuite>'
            for invalid in (xml.replace('tests="1"', 'tests="0"'), xml.replace('errors="0"', 'errors="1"'),
                            xml.replace('skipped="0"', 'skipped="1"'), xml.replace('failures="0"', 'failures="1"')):
                path.write_text(invalid)
                with self.assertRaises(ValueError):
                    contracts.report(path, "Suite", [])
            path.write_text(xml)
            with self.assertRaises(ValueError):
                contracts.report(path, "Suite", ["check", "another"])
            contracts.report(path, "Suite", ["check"])


if __name__ == "__main__":
    unittest.main()
