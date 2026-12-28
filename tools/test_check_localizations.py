import unittest
import xml.etree.ElementTree as ET

from check_localizations import compare


class LocalizationCheckTest(unittest.TestCase):
    def compare(self, base, target, locale="es"):
        return compare(ET.fromstring(f"<resources>{base}</resources>"),
                       ET.fromstring(f"<resources>{target}</resources>"), locale)[0]

    def test_reordered_arguments_and_percent_are_ok(self):
        self.assertEqual([], self.compare(
            '<string name="text">%1$s %2$d%%</string>',
            '<string name="text">%2$d%%: %1$s</string>'))

    def test_missing_wrong_format_or_nontranslatable(self):
        errors = self.compare(
            '<string name="text">%1$d</string><string name="other">Other</string><string name="brand" translatable="false">Name</string>',
            '<string name="text">%1$s</string><string name="brand">Name</string>')
        self.assertTrue(any("missing other" in e for e in errors))
        self.assertTrue(any("format arguments" in e for e in errors))
        self.assertTrue(any("nontranslatable brand" in e for e in errors))

    def test_spanish_plural_requires_one_other_and_matching_format(self):
        source = '<plurals name="n"><item quantity="one">%1$d thing</item><item quantity="other">%1$d things</item></plurals>'
        self.assertEqual([], self.compare(source, '<plurals name="n"><item quantity="one">%1$d cosa</item><item quantity="other">%1$d cosas</item></plurals>'))
        self.assertTrue(self.compare(source, '<plurals name="n"><item quantity="other">%1$s cosas</item></plurals>'))
        # Languages with other categories may add them; every added form must keep arguments.
        self.assertEqual([], self.compare(source, '<plurals name="n"><item quantity="other">%1$d</item><item quantity="few">%1$d</item></plurals>', "ar"))


    def test_string_arrays_preserve_order_length_and_format_arguments(self):
        source = '<string-array name="modes"><item>@string/device</item><item>Fixed %1$d%%</item></string-array>'
        self.assertEqual([], self.compare(source,
            '<string-array name="modes"><item>@string/device</item><item>Fijo %1$d%%</item></string-array>'))
        errors = self.compare(source,
            '<string-array name="modes"><item>@string/other</item><item>Fijo %1$s</item><item>Extra</item></string-array>')
        self.assertTrue(any("array length" in e for e in errors))
        self.assertTrue(any("resource reference" in e for e in errors))
        self.assertTrue(any("format arguments" in e for e in errors))
