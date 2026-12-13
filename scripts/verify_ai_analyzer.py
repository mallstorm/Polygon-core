#!/usr/bin/env python3
from pathlib import Path
r=Path(__file__).resolve().parents[1]
b=r/"patches/tg13/overlay/TMessagesProj/src/main/java"
ui=(b/"org/telegram/ui/TelePremiumAnalyzerActivity.java").read_text()
core=b/"org/telegram/messenger/telepremium/aicenter"
sync=(core/"CenterSync.java").read_text()
store=(core/"CenterStore.java").read_text()
assert 'MAX_SOURCES' not in ui and 'msg:' not in ui
assert 'center_lock' in ui
assert 'AES/GCM/NoPadding' in (core/'CenterEnvelope.java').read_text() and 'AndroidKeyStore' in store
assert 'CenterEnvelope.seal' in store and 'CenterEnvelope.open' in store
assert 'TL_messages_getHistory' in sync and 'TL_messages_getDialogs' in sync
assert not any(x in sync for x in ['markDialogAsRead(', 'sendMessage(', 'joinChannel('])
assert 'protectedMedia' in sync and 'isEncryptedDialog' in sync
for entry in ['TelePremiumCenterActivity.java','TelePremiumClassicDrawer.java']:
 assert 'new TelePremiumAnalyzerActivity()' in (b/'org/telegram/ui'/entry).read_text()
routes=(core/"CenterRoutes.java").read_text()
navigation=(b/"org/telegram/ui/PolygonAnalyzerNavigation.java").read_text()
assert 'BRAND = "Polygon AI Analyzer"' in routes
assert 'CenterRoutes.primary()' in navigation and 'setSelected(on)' in navigation
assert 'CenterRoutes.tools()' in ui and 'TelePremiumShell.isPolygon() ? PolygonDesign.PROVIDER' in ui
assert 'navigationHost.setVisibility(unlocked && indexReady ? View.VISIBLE : View.GONE)' in ui
assert 'uiHandler.postDelayed(indexLoadTimeout, 25_000)' in ui
assert 'showIndexLoadError' in ui and 'cancelIndexLoad();' in ui
assert 'request == indexLoadRequest && unlocked && foreground' in ui
idx=(core/"CenterIndex.java").read_text()
assert 'if (!current.getAsBoolean()) return;' in idx and 'done.run("indexChanged");' in idx
assert idx.index('if (!current.getAsBoolean()) return;') < idx.index('messages.clear();')
assert 'summaryReport = null;' in ui and 'analystReport = null;' in ui
chat=ui[ui.index("private static final class AgentTurn"):ui.index("private void startReport(")]
assert 'CenterAgentIntent.parse(question' in chat
assert 'scope.sources.add(source.key())' in chat and 'scope.authors.add(author)' in chat
assert 'scope.to = Math.floorDiv(toMillis - 1, 1000L)' in chat
assert 'CenterStore.get().put(source.account, source.owner, "agent_pin"' in chat
assert 'CenterIndex.setting("consent"' not in chat
assert 'CenterAi.runWithOneTimeConsent(rows, Collections.singletonList(source)' in chat
assert 'source.covers(scope.from, scope.to)' in chat and 'c.verified()' in chat
assert 'CenterTaskService.enqueue(Collections.singletonList(video)' in chat
preview=(b/"org/telegram/ui/PolygonCenterMediaPreview.java").read_text()
gallery=(b/"org/telegram/ui/TelePremiumCloudGalleryActivity.java").read_text()
assert 'PolygonCenterMediaPreview.bindPoster(poster, preview, m,' in ui
assert 'play.setOnClickListener(v -> playAt(m, 0))' in ui
assert 'openMediaPhoto(m, list)' in ui and 'TelePremiumCloudGalleryActivity.open(host, entries, selected)' in ui
assert 'FileStreamLoadOperation.prepareUri(message.account, d, original)' in preview
assert 'new VideoPlayer(false, false)' in preview and 'new TelePremiumPlayerKit(host)' in preview
assert 'TelePremiumPlaybackController' not in preview and 'TelePremiumMediaLibraryStore' not in preview
assert 'deleteCopy(temporary)' in preview and 'CenterMedia.checkIndexed(m)' in preview
assert '!valid(entry)' in gallery and 'previewCancel.set(true)' in gallery
assert 'optBoolean("secure", true)' not in ui and 'optBoolean("secure", false)' in preview
assert 'options.setOnClickListener(v -> showAgentContext())' in ui
assert 'body.addView(context, margins' not in chat
submit=chat[chat.index("private void submitAgent"):chat.index("private boolean agentActive")]
assert submit.index("appendAgentTurn(turn)") < submit.index("if (source == null)")
assert submit.count("appendAgentTurn(turn)") == 1
print('Polygon AI Analyzer routes, scoped chat, evidence and consent wiring passed')
