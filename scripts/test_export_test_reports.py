"""Privacy regression for CI's JUnit artifact exporter (Python standard library only)."""
import importlib.util
from pathlib import Path
import tempfile
import unittest
import xml.etree.ElementTree as ET

spec = importlib.util.spec_from_file_location("exporter", Path(__file__).with_name("export-test-reports.py"))
exporter = importlib.util.module_from_spec(spec)
spec.loader.exec_module(exporter)


class ExportTestReportsTest(unittest.TestCase):
    def test_preserves_outcome_but_excludes_properties_logs_and_exception_content(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "surefire-reports").mkdir()
            (root / "surefire-reports/TEST-example.xml").write_text('''
                <testsuite name="ExampleTest" tests="1" failures="1" time="0.1" hostname="private-host">
                  <properties><property name="password" value="sensitive-fixture"/></properties>
                  <testcase name="rejectsConflict" classname="ExampleTest" time="0.1">
                    <failure message="sensitive-fixture">sensitive-fixture</failure>
                    <system-out>sensitive-fixture</system-out><system-err>sensitive-fixture</system-err>
                  </testcase>
                </testsuite>''', encoding="utf-8")
            self.assertEqual(exporter.export_reports(root), 1)
            output = root / "public-test-reports/TEST-example.xml"
            self.assertNotIn("sensitive-fixture", output.read_text(encoding="utf-8"))
            suite = ET.parse(output).getroot()
            self.assertEqual(suite.attrib["failures"], "1")
            self.assertNotIn("hostname", suite.attrib)
            self.assertIsNotNone(suite.find("testcase/failure"))
            self.assertEqual(suite.find("testcase").attrib["name"], "rejectsConflict")

    def test_empty_reports_directory_is_allowed_after_an_early_build_failure(self):
        with tempfile.TemporaryDirectory() as directory:
            self.assertEqual(exporter.export_reports(Path(directory)), 0)


if __name__ == "__main__":
    unittest.main()
