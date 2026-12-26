"""Turn screen text into numbers, and rules.txt into rules. No device needed."""
import operator
import re
from dataclasses import dataclass

UNITS = {"": 1, "K": 1e3, "M": 1e6, "B": 1e9, "T": 1e12}
SECONDS = {"s": 1, "m": 60, "h": 3600}
OPS = {"<": operator.lt, "<=": operator.le, ">": operator.gt, ">=": operator.ge,
       "=": operator.eq, "==": operator.eq, "!=": operator.ne}
DEFAULT_EVERY = 300
NAME = r"[A-Za-z][\w-]*"


def one_number(text):
    """'12,345' -> 12345, '1.2M' -> 1200000, '01:30' -> 90. None if unclear."""
    if re.fullmatch(r"\d+(:\d\d){1,2}", text):
        total = 0
        for part in text.split(":"):
            total = total * 60 + int(part)
        return total
    m = re.fullmatch(r"(\d+(?:[.,]\d+)*)([KMBT]?)", text.upper())
    if not m:
        return None
    digits, unit = m.groups()
    thousands = r"\d{1,3}(,\d{3})+" if unit else r"\d{1,3}(,\d{3})+|\d{1,3}(\.\d{3})+"
    if re.fullmatch(thousands, digits):
        digits = re.sub(r"[.,]", "", digits)
    digits = digits.replace(",", ".")
    if digits.count(".") > 1:
        return None
    value = round(float(digits) * UNITS[unit], 3)
    return int(value) if value.is_integer() else value


def parse_reading(text):
    """Return (value, maximum). '3/50' gives (3, 50); '3' gives (3, None)."""
    text = re.sub(r"\s", "", text).replace("O", "0").replace("o", "0")
    parts = text.split("/")
    if len(parts) > 2:
        return None, None
    values = [one_number(p) for p in parts]
    if None in values:
        return None, None
    return values[0], values[1] if len(values) == 2 else None


@dataclass
class Rule:
    line: int
    text: str
    conditions: list   # ("see", picture, wanted) or (reading, operator, number or reading)
    actions: list
    every: int

    def holds(self, values, sees):
        for a, b, c in self.conditions:
            if a == "see":
                if sees(b) != c:
                    return False
                continue
            left = values.get(a)
            right = values.get(c) if isinstance(c, str) else c
            if left is None or right is None or not OPS[b](left, right):
                return False
        return True


def parse_condition(text):
    m = re.fullmatch(rf"(not\s+)?see\s+({NAME})", text)
    if m:
        return "see", m.group(2), not m.group(1)
    m = re.fullmatch(rf"({NAME})\s*(<=|>=|==|!=|<|>|=)\s*(\S+)", text)
    if m:
        name, op, right = m.groups()
        number = one_number(right)
        if number is not None or re.fullmatch(NAME, right):
            return name, op, right if number is None else number
    raise ValueError(f"cannot understand the condition '{text}'")


def parse_rules(text, readings, pictures, actions):
    """Parse every line, checking names. Raises ValueError naming the line."""
    rules = []
    known = set(readings) | {r + "_max" for r in readings}
    for n, line in enumerate(text.splitlines(), 1):
        line = line.split("#")[0].strip()
        if not line:
            continue
        try:
            m = re.fullmatch(r"when\s+(.+?)\s+do\s+(.+?)(?:\s+every\s+(\d+)\s*([smh]))?", line)
            if not m:
                raise ValueError("write it as: when <conditions> do <actions> every <time>")
            conds = [parse_condition(c.strip()) for c in re.split(r"\s+and\s+", m.group(1))]
            todo = [a.strip() for a in m.group(2).split(",")]
            for a, b, c in conds:
                if a == "see":
                    if b not in pictures:
                        raise ValueError(f"there is no picture called '{b}'")
                    continue
                for name in (a, c):
                    if isinstance(name, str) and name not in known:
                        raise ValueError(f"there is no reading called '{name}'")
            for a in todo:
                if a not in actions:
                    raise ValueError(f"there is no action called '{a}'")
        except ValueError as e:
            raise ValueError(f"rules.txt line {n}: {e}") from None
        every = int(m.group(3)) * SECONDS[m.group(4)] if m.group(3) else DEFAULT_EVERY
        rules.append(Rule(n, line, conds, todo, every))
    return rules
