"""Offline tests for import_survey_answers.py: run `python3 -m unittest scripts/test_import_survey_answers.py`."""

import csv
import datetime
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import import_survey_answers as imp  # noqa: E402


class CleanCellTest(unittest.TestCase):
    def test_values(self):
        self.assertEqual(imp.clean_cell(None), "")
        self.assertEqual(imp.clean_cell(" -Not Set-"), "")
        self.assertEqual(imp.clean_cell("-NOT SET- "), "")
        self.assertEqual(imp.clean_cell("   "), "")
        self.assertEqual(imp.clean_cell(8.0), "8")
        self.assertEqual(imp.clean_cell(8.5), "8.5")
        self.assertEqual(imp.clean_cell(0.1 + 0.2), "0.3")
        self.assertEqual(imp.clean_cell(42), "42")
        self.assertEqual(imp.clean_cell(True), "Yes")
        self.assertEqual(imp.clean_cell(datetime.datetime(2025, 3, 8)), "2025-03-08")
        self.assertEqual(imp.clean_cell(datetime.datetime(2025, 3, 8, 9, 30)), "2025-03-08T09:30:00")
        self.assertEqual(imp.clean_cell(datetime.date(2025, 3, 8)), "2025-03-08")
        self.assertEqual(imp.clean_cell("  Payments "), "Payments")


class CsvGroupingTest(unittest.TestCase):
    def setUp(self):
        handle = tempfile.NamedTemporaryFile("w", suffix=".csv", delete=False, newline="", encoding="utf-8")
        writer = csv.writer(handle)
        writer.writerow([" Title ", "apms id", "Application", "Completeness Score", "Tier", "Owner", ""])
        writer.writerow(["VA Questionnaire", "00001", "00001: Alpha", "80%", "2", " -Not Set-", "x"])
        writer.writerow(["VA Questionnaire", "00002", "00002: Beta", "50%", "1", "Pat", ""])
        writer.writerow(["VA Questionnaire", "", "orphan", "", "", "", ""])
        writer.writerow(["", "", "", "", "", "", ""])
        writer.writerow(["VA Questionnaire", "00001", "00001: Alpha v2", "90%", "3", "Sam", ""])
        writer.writerow(["Other Survey", "00001", "00001: Alpha", "", "1", "", ""])
        handle.close()
        self.path = handle.name

    def tearDown(self):
        os.unlink(self.path)

    def load(self):
        headers, rows = imp.read_table(self.path)
        title = imp.find_column(headers, "Title")
        key = imp.find_column(headers, "APMS ID")
        columns = imp.question_columns(headers, title, key, "Completeness")
        return headers, rows, title, key, columns

    def test_headers_and_columns(self):
        headers, _rows, title, key, columns = self.load()
        self.assertEqual(headers[0], "Title")  # stripped
        self.assertEqual((title, key), (0, 1))  # case-insensitive match
        self.assertEqual([headers[i] for i in columns], ["Application", "Tier", "Owner"])

    def test_grouping_last_row_wins(self):
        headers, rows, title, key, columns = self.load()
        groups, duplicates, blank_key_rows, blank_title = imp.group_rows(headers, rows, title, key, columns)
        # Ordered by each group's last row: 00002, then 00001 (rewritten on row 5), then Other Survey.
        self.assertEqual([(g["title"], g["key"]) for g in groups.values()],
                         [("VA Questionnaire", "00002"), ("VA Questionnaire", "00001"), ("Other Survey", "00001")])
        self.assertEqual(duplicates, 1)
        self.assertEqual(blank_key_rows, 1)  # the orphan row; the empty row is not counted
        self.assertEqual(blank_title, [])
        self.assertEqual(groups[imp.group_key("VA Questionnaire", "00001")]["answers"], [
            {"question": "Application", "answer": "00001: Alpha v2"},
            {"question": "Tier", "answer": "3"},
            {"question": "Owner", "answer": "Sam"},
        ])
        self.assertEqual(groups[imp.group_key("VA Questionnaire", "00002")]["answers"][2], {"question": "Owner", "answer": "Pat"})

    def test_not_set_is_blank(self):
        headers, rows, title, key, columns = self.load()
        groups, *_ = imp.group_rows(headers, rows[:1], title, key, columns)
        self.assertEqual(groups[imp.group_key("VA Questionnaire", "00001")]["answers"][2],
                         {"question": "Owner", "answer": ""})

    def test_case_variants_collapse_and_last_row_is_sent(self):
        headers = ["Title", "APMS ID", "Tier"]
        rows = [
            ["VA Questionnaire", "app-1", "1"],
            ["va questionnaire ", "APP-1", "2"],
            ["VA Questionnaire", "app-2", "5"],
            ["VA QUESTIONNAIRE", " App-1 ", "3"],
        ]
        groups, duplicates, _blank, _no_title = imp.group_rows(headers, rows, 0, 1, [2])
        self.assertEqual(duplicates, 2)
        self.assertEqual(len(groups), 2)
        last = list(groups.values())[-1]
        self.assertEqual((last["title"], last["key"]), ("VA QUESTIONNAIRE", "App-1"))
        self.assertEqual(last["answers"], [{"question": "Tier", "answer": "3"}])


class XlsxTest(unittest.TestCase):
    def test_reads_first_sheet_with_typed_cells(self):
        try:
            import openpyxl
        except ImportError:
            self.skipTest("openpyxl not installed")
        workbook = openpyxl.Workbook()
        sheet = workbook.active
        sheet.append(["Title", "APMS ID", "Tier", "Reviewed"])
        sheet.append(["VA Questionnaire", "01188", 8.0, datetime.datetime(2025, 3, 8)])
        workbook.create_sheet("Second").append(["ignored"])
        with tempfile.TemporaryDirectory() as directory:
            path = os.path.join(directory, "q.xlsx")
            workbook.save(path)
            headers, rows = imp.read_table(path)
        columns = imp.question_columns(headers, 0, 1, "Completeness")
        groups, *_ = imp.group_rows(headers, rows, 0, 1, columns)
        self.assertEqual(groups[imp.group_key("VA Questionnaire", "01188")]["answers"],
                         [{"question": "Tier", "answer": "8"}, {"question": "Reviewed", "answer": "2025-03-08"}])

    def test_zero_formatted_numeric_key_is_padded(self):
        try:
            import openpyxl
        except ImportError:
            self.skipTest("openpyxl not installed")
        workbook = openpyxl.Workbook()
        sheet = workbook.active
        sheet.append(["Title", "APMS ID", "Tier"])
        sheet.append(["VA Questionnaire", 1188, 4])
        sheet["B2"].number_format = "00000"
        sheet["C2"].number_format = "00000"  # only the key column is padded
        sheet.append(["VA Questionnaire", 2200, 1])  # General format: left alone
        with tempfile.TemporaryDirectory() as directory:
            path = os.path.join(directory, "q.xlsx")
            workbook.save(path)
            headers, rows = imp.read_table(path, key_column="APMS ID")
        groups, *_ = imp.group_rows(headers, rows, 0, 1, [2])
        self.assertEqual([g["key"] for g in groups.values()], ["01188", "2200"])
        self.assertEqual(groups[imp.group_key("VA Questionnaire", "01188")]["answers"],
                         [{"question": "Tier", "answer": "4"}])


class CsvEncodingTest(unittest.TestCase):
    def test_cp1252_fallback(self):
        with tempfile.NamedTemporaryFile("wb", suffix=".csv", delete=False) as handle:
            handle.write("Title,APMS ID,Owner\nVA Questionnaire,1,Jos\u00e9\n".encode("cp1252"))
        try:
            headers, rows = imp.read_table(handle.name)
        finally:
            os.unlink(handle.name)
        self.assertEqual(rows[0][2], "Jos\u00e9")


if __name__ == "__main__":
    unittest.main()
