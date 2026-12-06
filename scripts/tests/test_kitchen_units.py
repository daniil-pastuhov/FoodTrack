"""Offline checks of the density table behind "Other measures" (a recipe amount in other units).

The table's one source is shared/src/androidHostTest/fixtures/kitchen_units.json; this checks that
the code generated from it for both apps is up to date (scripts/gen_kitchen_units.py), that every
value follows from its named USDA FoodData Central portion, and that the entries are complete.
Name matching itself is tested on both platforms against the same file (KitchenUnitsFixtureTest,
iosApp/RecipeConfigCheck/check.sh). Standard library only.
"""
import importlib.util
import json
import pathlib
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
SPEC = importlib.util.spec_from_file_location("gen_kitchen_units", ROOT / "scripts" / "gen_kitchen_units.py")
GEN = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(GEN)

PORTION_ML = {"cup": 236.588, "tbsp": 14.7868, "tsp": 4.92892, "fl oz": 29.5735}
LANGUAGES = {"en", "ru", "nb", "es", "de", "fr", "sv", "da", "it", "pl", "uk"}


class KitchenUnitsTableTest(unittest.TestCase):
    def setUp(self):
        self.data = json.loads(GEN.FIXTURE.read_text(encoding="utf-8"))

    def test_generated_code_is_up_to_date(self):
        for path, text in GEN.outputs().items():
            self.assertEqual(path.read_text(encoding="utf-8"), text, f"{path.relative_to(ROOT)} is stale: run scripts/gen_kitchen_units.py")

    def test_values_follow_from_their_source(self):
        for entry in self.data["densities"]:
            source = entry["source"]
            amount, unit = source["portion"].split(" ", 1)
            expected = round(source["grams"] / (float(amount) * PORTION_ML[unit]), 4)
            self.assertAlmostEqual(expected, entry["gramsPerMl"], places=4, msg=entry["id"])
            self.assertIsInstance(source["fdcId"], int, entry["id"])
            self.assertTrue(source["description"], entry["id"])
            # A cooking ingredient lighter than 0.2 g/ml or heavier than 2 g/ml is a typo.
            self.assertTrue(0.2 < entry["gramsPerMl"] < 2.0, entry["id"])

    def test_entries_are_complete(self):
        ids = [entry["id"] for entry in self.data["densities"]]
        self.assertEqual(len(ids), len(set(ids)))
        for entry in self.data["densities"]:
            self.assertIn("en", entry["names"], entry["id"])
            self.assertLessEqual(set(entry["names"]), LANGUAGES, entry["id"])
            for language, names in entry["names"].items():
                self.assertTrue(names, f"{entry['id']} {language}")
                for name in names:
                    self.assertEqual(name, name.strip().lower(), f"{entry['id']}: {name!r}")
        self.assertLessEqual(set(self.data["ignoredWords"]), LANGUAGES)


if __name__ == "__main__":
    unittest.main()
