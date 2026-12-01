#!/usr/bin/env python3
"""run.py - run one function of mac.py for vdos, after the owner said yes:

    python3 run.py <function> '<json values>' [--dry]

It refuses functions whose risk is "never" (they are on the map only), refuses names that are not in mac.py, and prints what the
function gave back. --dry says what it would run and runs nothing. Exit 0 = it ran.
"""
import importlib.util
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent


def main():
    if len(sys.argv) < 2:
        print("usage: run.py <function> '<json values>' [--dry]"); sys.exit(2)
    name = sys.argv[1]
    try:
        values = json.loads(sys.argv[2]) if len(sys.argv) > 2 and not sys.argv[2].startswith("--") else {}
    except ValueError:
        print("the values are not readable"); sys.exit(2)
    spec = importlib.util.spec_from_file_location("mac", HERE / "mac.py")
    mac = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mac)
    fn = mac.ACTIONS.get(name)
    if fn is None:
        print(f"mac.py has no {name}()"); sys.exit(2)
    if fn.meta.get("risk") == "never":
        print(f"{name}() is on the map only: vdos never runs it by voice"); sys.exit(3)
    missing = [k for k, v in values.items() if v is None]
    if missing:
        print(f"{name}() needs {', '.join(missing)}: say it with the value (for example \"... for cheap flights\")"); sys.exit(5)
    shown = ", ".join(f"{k}={v!r}" for k, v in values.items())
    if "--dry" in sys.argv and not fn.meta.get("reads"):                 # reading changes nothing, so it runs even in a dry run
        if not fn.meta.get("dry_ok"):
            print(f"(dry run) would run mac.{name}({shown})"); return
        import os
        os.environ["VDOS_DRY"] = "1"                                     # this action says itself what it would do, and does nothing
    try:
        out = fn(**values)
    except NotImplementedError as e:
        print(f"{name}() is not wired yet: {e}"); sys.exit(4)
    except TypeError as e:
        print(f"{name}() needs other values: {e}"); sys.exit(5)
    except RuntimeError as e:                                          # an action's own words for what went wrong
        print(str(e)); sys.exit(1)
    except Exception as e:
        print(f"{name}() did not work: {type(e).__name__}: {e}"); sys.exit(1)
    print(out if out not in (None, "") else "Done.")


if __name__ == "__main__":
    main()
