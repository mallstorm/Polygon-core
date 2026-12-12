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
assert 'navigationHost.setVisibility(unlocked ? View.VISIBLE : View.GONE)' in ui
assert 'summaryReport = null;' in ui and 'analystReport = null;' in ui
print('Polygon AI Analyzer route, brand and privacy wiring passed')
