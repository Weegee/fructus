# SPDX-License-Identifier: GPL-3.0-or-later
"""chain.json: the fixed uniforms of a pass take their GL type from the JSON literal (5 is an int, 5.0 a float),
so every literal has to match the type its shader declares."""

import json
import re
import unittest

import fructus_render as fr

DECLARATION = r"^\s*uniform\s+(?:(?:highp|mediump|lowp)\s+)?(int|float)\s+{name}\s*[;\[]"


def literal_type(value) -> str:
    return "float" if isinstance(value, float) else "int"


class ChainUniformTypes(unittest.TestCase):
    def test_fixed_uniforms_match_the_declared_type(self):
        chain = json.loads((fr.SHADER_DIR / "chain.json").read_text(encoding="utf-8"))
        checked = 0
        for p in chain["passes"] + chain["analysis"]["passes"]:
            source = (fr.SHADER_DIR / p["fragment"]).read_text(encoding="utf-8")
            for name, value in p.get("uniforms", {}).items():
                with self.subTest(pass_=p["name"], uniform=name):
                    found = re.search(DECLARATION.format(name=re.escape(name)), source, re.M)
                    self.assertIsNotNone(found, f"{p['fragment']} declares no int or float uniform {name}")
                    self.assertEqual(literal_type(value), found.group(1),
                                     f"{p['name']}: {name} is {value!r} in chain.json but {found.group(1)} in {p['fragment']}")
                checked += 1
        self.assertGreater(checked, 10)

    def test_the_check_tells_an_int_from_a_float(self):
        self.assertEqual("int", literal_type(json.loads("1")))
        self.assertEqual("float", literal_type(json.loads("1.0")))
        self.assertEqual("float", literal_type(json.loads("1e-3")))


if __name__ == "__main__":
    unittest.main()
