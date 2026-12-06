"""Exercise the compose entity pipeline on the JVM, without an Android device."""

from pathlib import Path
import re
import subprocess
import textwrap


MAIN = Path(__file__).resolve().parents[1] / "TMessagesProj/src/main/java"
FIXTURE = Path(__file__).with_name("markdown") / "MarkdownFormattingTest.java"


def _method(source, signature):
    start = source.index(f"\n    {signature}") + 1
    return source[start:source.index("\n    }", start) + len("\n    }")]


def test_only_typed_markdown_is_optional(tmp_path):
    controller = (MAIN / "org/telegram/messenger/MediaDataController.java").read_text(encoding="utf-8")
    start = controller.index("    private static Pattern BOLD_PATTERN")
    patterns = controller[start:controller.index(";", start) + 1]
    start = controller.index("    public void addStyle(int flags")
    end = controller.index("    public static void offsetEntities(", start)
    logic = [patterns, controller[start:end]]
    logic += [_method(controller, signature) for signature in (
        "private static boolean checkInclusion(", "private static boolean checkIntersection(",
        "public CharSequence substring(", "private static CharacterStyle createNewSpan(",
        "public static void addStyleToText(", "private CharSequence parsePattern(",
        "private static void removeOffset4After(",
    )]
    helper = (MAIN / "tw/nekomimi/nekogram/helpers/EntitiesHelper.java").read_text(encoding="utf-8")
    helper = helper[helper.index("public class EntitiesHelper"):].replace("public class", "static class", 1)
    utilities = (MAIN / "org/telegram/messenger/AndroidUtilities.java").read_text(encoding="utf-8")
    source = FIXTURE.read_text(encoding="utf-8")
    source = source.replace("    // INSERT_ENTITIES_HELPER", textwrap.indent(helper, "    "))
    source = source.replace("        // INSERT_ENTITY_METHODS", textwrap.indent("\n\n".join(logic), "    "))
    source = source.replace("        // INSERT_TRIM", textwrap.indent(_method(utilities, "public static CharSequence getTrimmedString("), "    "))
    runner = tmp_path / FIXTURE.name
    runner.write_text(source, encoding="utf-8")
    subprocess.run(["javac", "-encoding", "UTF-8", "-d", str(tmp_path), str(runner)], check=True)
    subprocess.run(["java", "-cp", str(tmp_path), "MarkdownFormattingTest"], check=True)


def test_composer_keeps_extracted_entities_for_send_and_edit():
    composer = (MAIN / "org/telegram/ui/Components/ChatActivityEnterView.java").read_text(encoding="utf-8")
    send = _method(composer, "public boolean processSendingText(")
    assert "new CharSequence[]{ part }" in send  # Pass the current chunk, not the whole draft.
    assert "getEntitiesWithMarkdownOverride(message, supportsNewEntities, internalParams.withMarkdown)" in send
    before_params = send[send.index("MessageObject.SendAnimationData sendAnimationData ="):send.index("SendMessagesHelper.SendMessageParams params =")]
    assert not re.search(r"\b(?:entities|message\[0\])\s*=", before_params)
    assert re.search(r"SendMessageParams\.of\(message\[0\]\.toString\(\),[^;]+, entities,", send)

    edit = _method(composer, "public void doneEditingMessage(boolean")
    assert "getEntities(message, supportsSendingNewEntities(), withMarkdown)" in edit
    assert "editingQuotePrefix.prependEntities(message[0], entities)" in edit
    assert "editingMessageObject.editingMessage = message[0];" in edit
    assert "editingMessageObject.editingMessageEntities = entities;" in edit


def test_markdown_actions_separate_the_global_default_from_one_send():
    composer = (MAIN / "org/telegram/ui/Components/ChatActivityEnterView.java").read_text(encoding="utf-8")
    settings = (MAIN / "app/exteraless/settings/OpenExteraChatsActivity.java").read_text(encoding="utf-8")
    assert "setShowDisableMarkdown(true)" not in composer
    assert 'disableMarkdownRow = addRow("disableMarkdown", "DisableMarkdown");' in settings
    assert "if (position == disableMarkdownRow) return NaConfig.INSTANCE.getDisableMarkdown();" in settings
    assert ".containsMarkdown(messageEditText.getTextToUse(), supportsSendingNewEntities())" in composer
    assert "SendMessageInternalParams.markdown(withoutMarkdown)" in composer
