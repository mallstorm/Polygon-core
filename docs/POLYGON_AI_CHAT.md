# Polygon AI Chat

The Polygon home AI menu presents two independent destinations: AI Chat and AI Analyzer.
The chat reads existing AI Connections without introducing duplicate credentials.
Changing a model or connection does not create another chat. Sending recent
text to a different connection requires confirmation. Analyzer handoff inserts
a bounded, editable draft of the report summary, not the original messages or
their attachments, with no request sent until the user presses Send.

Model discovery reuses the existing connection adapters. Text uses the shared
streaming gateway, with cancellation. Image mode is offered for transport-backed
models: YandexART, the supported Gemini subscription image path and the existing
official ChatGPT Responses image adapter. Unsupported image models do not appear.
This does not add universal image endpoints to every configured connection.

The local history is isolated by Telegram account ID and encrypted using the
existing Android Keystore-backed store. Up to 40 conversations and 160 turns per
conversation; the bounded request includes at most 22 recent text turns and the
current user prompt. Old attachments are not automatically sent again. User
attachments and generated images live in app-private storage and export only
via the Android file picker. Text and Markdown export contents only, not
credentials, URIs or local file paths. Typical attachment limits: 512 KB for text,
8 MB per selected image or PDF, five PDF pages in the shared gateway.

## Interface

Version 727309 uses a compact model selector and searchable model sheet, separate
chat history, a full-width assistant transcript and a rounded composer. The
attachment sheet provides camera, photos and files; a photo is included only
after the normal attachment confirmation. Markdown headings, bullets and
emphasis are rendered natively; code fences are shown as text with an expandable
preview and never executed. Connections, model routing and the chat storage
format are unchanged.

## Device smoke checks

1. Open Chats → AI icon → AI Chat, select an existing connection and model, send
   a short question and stop the next answer. Leave/reopen and check history.
2. Switch to a different configured provider, cancel the proposed history send
   once, and verify nothing is sent until confirmation.
3. Attach a small local file; verify confirmation names the connection. Check
   unsupported attachments fail visibly. Try an existing supported image
   provider, export the image and a Markdown article.
4. From an Analyzer report select Discuss in AI Chat. Verify only the draft
   appears and the composer does not send automatically.
5. Verify another signed-in account cannot open the first account's local history.
