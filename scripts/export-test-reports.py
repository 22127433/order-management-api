"""Export only test identifiers, outcomes and timings; exclude logs and JVM properties."""
from pathlib import Path
import xml.etree.ElementTree as ET


def export_reports(root: Path) -> int:
    destination = root / "public-test-reports"
    destination.mkdir(parents=True, exist_ok=True)
    count = 0
    for directory in ("surefire-reports", "failsafe-reports"):
        for source in sorted((root / directory).glob("TEST-*.xml")):
            original = ET.parse(source).getroot()
            suite = ET.Element("testsuite", {
                key: original.attrib[key]
                for key in ("name", "tests", "failures", "errors", "skipped", "time")
                if key in original.attrib
            })
            for case in original.findall("testcase"):
                safe_case = ET.SubElement(suite, "testcase", {
                    key: case.attrib[key] for key in ("name", "classname", "time") if key in case.attrib
                })
                for outcome in ("failure", "error", "skipped"):
                    if case.find(outcome) is not None:
                        # Exception messages, stack traces and stdout can contain credentials or payloads.
                        ET.SubElement(safe_case, outcome)
            ET.ElementTree(suite).write(destination / source.name, encoding="utf-8", xml_declaration=True)
            count += 1
    return count


if __name__ == "__main__":
    print(f"Exported {export_reports(Path('target'))} sanitized test report files.")
