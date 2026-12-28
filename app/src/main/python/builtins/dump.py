ID = "dump"
NAME = "Dump"
VERSION = "1.0.0"
AUTHOR = "Ophis"
DESCRIPTION = "Capture current screen node tree JSON to RAM buffer."
ENABLED = True
COMMANDS = ["dump"]

import sdk
from sdk.errors import SdkError

s = sdk.app.session("*")


@s.cmd("dump", match="end", auto_clear=False)
def dump(ctx):
    try:
        count = sdk.dump()
    except SdkError:
        sdk.toast("Could not dump screen")
        return
    try:
        ctx.set_text(ctx.before)
    except SdkError:
        pass
    sdk.toast(f"Screen dumped ({count} nodes)")
