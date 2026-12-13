#!/usr/bin/env python3
"""Assert the standalone chat has no implicit access to message data or Vault."""
from pathlib import Path
b=Path(__file__).resolve().parents[1]/"patches/tg13/overlay/TMessagesProj/src/main/java"
ui=b/"org/telegram/ui"
screen=(ui/"PolygonAiChatActivity.java").read_text()
bridge=(b/"org/telegram/messenger/telepremium/ai/TPOmni.kt").read_text()
assert "POLYGON_AI_CHAT" in (ui/"DialogsActivity.java").read_text()
assert "new PolygonAiChatActivity(draft.toString())" in (ui/"TelePremiumAnalyzerActivity.java").read_text()
assert not any(s in screen for s in ("MessagesController", "CenterStore", "CloudAccessGate", "VaultKey"))
assert "TPAiStore.list()" in screen and "TPAiStore.putPrivate(" in screen
assert "getClientUserId()" in screen
assert 'new TPOmni.ChatInput(old.role, old.text, "[]")' in screen
assert 'Intent.ACTION_OPEN_DOCUMENT' in screen and 'Intent.ACTION_CREATE_DOCUMENT' in screen
assert "pending.cancel(" in screen and "revision != token" in screen
assert "api.streamWithLegacyAuth" in bridge and "ModelCapabilities.canExecuteImageGeneration" in bridge
assert "api.generateSubscriptionProxyGeminiImage" in bridge and "api.generateImage" in bridge
assert 'showModelPicker' in screen and 'setOnScrollChangeListener' in screen
assert 'MediaStore.ACTION_IMAGE_CAPTURE' in screen and 'FLAG_GRANT_WRITE_URI_PERMISSION' in screen
assert 'addFormattedReply' in screen and 'TypefaceSpan("monospace")' in screen
assert 'new android.webkit.WebView(' not in screen and 'evaluateJavascript(' not in screen
print("Standalone chat routing, local storage, explicit upload/export and cancellation checks passed")
