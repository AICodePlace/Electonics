#!/usr/bin/env python3
"""Writes the in-app help (the i button) for the web app and the Android app from help.json.
Run it after changing help.json: python3 help/gen_help.py"""
import json
from pathlib import Path

HERE = Path(__file__).resolve().parent
HELP = json.loads((HERE / "help.json").read_text())

web = ["// Made by help/gen_help.py from help/help.json: change that file, then run the script.",
       "export const HELP: Record<string, { title: string; text: string[] }> = " + json.dumps(HELP, indent=2, ensure_ascii=False) + ";", ""]
(HERE.parent / "web/src/help.ts").write_text("\n".join(web))


def kt(s):
    return json.dumps(s, ensure_ascii=False).replace("$", "\\$")


lines = ["package com.aicodeplace.imagegen.core", "",
         "// Made by help/gen_help.py from help/help.json: change that file, then run the script.", "",
         "data class HelpTopic(val title: String, val text: List<String>)", "",
         "val HELP: Map<String, HelpTopic> = mapOf("]
for k, v in HELP.items():
    lines.append(f"    {kt(k)} to HelpTopic({kt(v['title'])}, listOf(")
    lines += [f"        {kt(t)}," for t in v["text"]]
    lines.append("    )),")
lines += [")", ""]
(HERE.parent / "android/core/src/main/kotlin/com/aicodeplace/imagegen/core/Help.kt").write_text("\n".join(lines))
print(len(HELP), "topics")
