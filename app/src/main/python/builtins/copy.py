ID = "copy"
NAME = "Copy"
VERSION = "1.0.0"
AUTHOR = "Ophis"
DESCRIPTION = "Copy the preceding text to clipboard."
ENABLED = True
COMMANDS = ["copy"]

import sdk
from sdk.errors import SdkError

s = sdk.app.session("*")


@s.cmd("copy", match="end", auto_clear=False)
def copy(ctx):
    trimmed = ctx.before.strip()
    if not trimmed:
        sdk.toast("Nothing to copy")
        return
    try:
        ctx.set_text(ctx.before)
    except SdkError:
        sdk.toast("Could not replace text")
        return
    try:
        sdk.clipboard.set(trimmed)
        sdk.toast("Copied to clipboard")
    except SdkError:
        sdk.toast("Clipboard operation failed")
