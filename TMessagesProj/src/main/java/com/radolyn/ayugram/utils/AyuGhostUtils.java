package com.radolyn.ayugram.utils;

import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.RequestDelegate;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_account;
import org.telegram.tgnet.tl.TL_stories;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import app.nimarkogram.messenger.NimarkoConfig;

public class AyuGhostUtils {

    private static final int OFFLINE_DELAY_MS = 1000;

    public static volatile boolean storyGhostSession;

    private static final Set<TLObject> bypassed = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    private static final java.util.Map<TLObject, Long> requestDialogs =
            Collections.synchronizedMap(new WeakHashMap<>());

    // Content-read requests contain message IDs but no peer.
    public static <T extends TLObject> T withDialog(T request, long dialogId) {
        requestDialogs.put(request, dialogId);
        return request;
    }

    public static <T extends TLObject> T bypass(T request) {
        bypassed.add(request);
        return request;
    }

    /**
     * The switch as it is saved, not only as this process cached it: a value the
     * settings screen wrote is honoured even if the field was read before the change.
     * Ghost privacy must never depend on when a static happened to be initialised.
     */
    public static boolean ghostEnabled(String preferenceKey, boolean cachedValue) {
        if (cachedValue) {
            return true;
        }
        try {
            return app.nimarkogram.messenger.NimarkoConfig.getPreferences().getBoolean(preferenceKey, false);
        } catch (Throwable t) {
            return false;
        }
    }

    public static Long getDialogId(TLRPC.InputPeer peer) {
        if (peer == null) return null;
        long dialogId;
        if (peer.chat_id != 0) {
            dialogId = -peer.chat_id;
        } else if (peer.channel_id != 0) {
            dialogId = -peer.channel_id;
        } else {
            dialogId = peer.user_id;
        }

        return dialogId;
    }

    public static Long getDialogId(TLRPC.InputChannel peer) {
        if (peer == null) return null;
        return -peer.channel_id;
    }

    public static Long getDialogId(TLRPC.TL_inputEncryptedChat peer) {
        if (peer == null) {
            return null;
        }
        return DialogObject.makeEncryptedDialogId(peer.chat_id);
    }

    public static ConnectionsManager getConnectionsManager() {
        return ConnectionsManager.getInstance(UserConfig.selectedAccount);
    }

    public static MessagesController getMessagesController() {
        return MessagesController.getInstance(UserConfig.selectedAccount);
    }

    public static MessagesStorage getMessagesStorage() {
        return MessagesStorage.getInstance(UserConfig.selectedAccount);
    }

    public static void markReadOnServer(int messageId, TLRPC.InputPeer peer, boolean internal) {
        markReadOnServer(UserConfig.selectedAccount, messageId, peer, internal);
    }

    public static void markReadOnServer(int account, int messageId, TLRPC.InputPeer peer, boolean internal) {
        TLObject req;
        if (peer instanceof TLRPC.TL_inputPeerChannel) {
            TLRPC.TL_channels_readHistory request = new TLRPC.TL_channels_readHistory();
            request.channel = MessagesController.getInputChannel(peer);
            request.max_id = messageId;
            req = request;
        } else {
            TLRPC.TL_messages_readHistory request = new TLRPC.TL_messages_readHistory();
            request.peer = peer;
            request.max_id = messageId;
            req = request;
        }

        // Explicit bypass instead of the old global one-shot flag: with one flag per
        // process another chat's read request could consume the permission first and
        // let its own receipt through.
        ConnectionsManager.getInstance(account).sendRequest(bypass(req), (response, error) -> {
            if (error == null) {
                if (response instanceof TLRPC.TL_messages_affectedMessages res) {
                    MessagesController.getInstance(account).processNewDifferenceParams(-1, res.pts, -1, res.pts_count);
                }
                if (internal) FileLog.d("GhostMode: Read-after-send request completed.");
                // Go offline after sending
                if (app.nimarkogram.messenger.NimarkoConfig.ghostOfflineAfterSend && !internal) {
                    Utilities.globalQueue.postRunnable(() -> performStatusRequest(account, true), OFFLINE_DELAY_MS);
                }
            }
        });
    }

    public static void markReadOnServer(MessageObject message, boolean internal) {
        final int account = message.currentAccount;
        int messageId = message.getId();
        long dialogId = message.getDialogId();
        TLRPC.EncryptedChat encryptedChat = MessagesController.getInstance(account).getEncryptedChat(DialogObject.getEncryptedChatId(dialogId));
        TLRPC.InputPeer inputPeer = MessagesController.getInstance(account).getInputPeer(message.messageOwner.peer_id);
        boolean readMessageContents = message.isVoice() || message.isRoundVideo();
        TLObject req;
        if (inputPeer instanceof TLRPC.TL_inputPeerChannel) {
            if (readMessageContents) {
                TLRPC.TL_channels_readMessageContents request = new TLRPC.TL_channels_readMessageContents();
                request.channel = MessagesController.getInputChannel(inputPeer);
                request.id.add(messageId);
                req = request;
            } else {
                TLRPC.TL_channels_readHistory request = new TLRPC.TL_channels_readHistory();
                request.channel = MessagesController.getInputChannel(inputPeer);
                request.max_id = messageId;
                req = request;
            }
        } else if (encryptedChat != null) {
            TLRPC.TL_messages_readEncryptedHistory request = new TLRPC.TL_messages_readEncryptedHistory();
            request.peer = new TLRPC.TL_inputEncryptedChat();
            request.peer.chat_id = encryptedChat.id;
            request.peer.access_hash = encryptedChat.access_hash;
            request.max_date = message.messageOwner.date != 0 ? message.messageOwner.date : ConnectionsManager.getInstance(account).getCurrentTime();
            req = request;
        } else if (readMessageContents) {
            TLRPC.TL_messages_readMessageContents request = new TLRPC.TL_messages_readMessageContents();
            request.id.add(messageId);
            req = request;
        } else {
            TLRPC.TL_messages_readHistory request = new TLRPC.TL_messages_readHistory();
            request.peer = inputPeer;
            request.max_id = messageId;
            req = request;
        }

        // Explicit bypass instead of the old global one-shot flag: with one flag per
        // process another chat's read request could consume the permission first and
        // let its own receipt through.
        ConnectionsManager.getInstance(account).sendRequest(bypass(req), (response, error) -> {
            if (error == null) {
                if (response instanceof TLRPC.TL_messages_affectedMessages res) {
                    MessagesController.getInstance(account).processNewDifferenceParams(-1, res.pts, -1, res.pts_count);
                }
                if (internal) FileLog.d("GhostMode: Read-after-send request completed.");
                // Go offline after sending
                if (app.nimarkogram.messenger.NimarkoConfig.ghostOfflineAfterSend && !internal) {
                    Utilities.globalQueue.postRunnable(() -> performStatusRequest(account, true), OFFLINE_DELAY_MS);
                }
            }
        });
    }

    public static void performStatusRequest(Boolean offline) {
        performStatusRequest(UserConfig.selectedAccount, offline);
    }

    public static void performStatusRequest(int account, boolean offline) {
        TL_account.updateStatus offlineRequest = new TL_account.updateStatus();
        offlineRequest.offline = offline;

        ConnectionsManager.getInstance(account).sendRequest(offlineRequest, (response, error) -> FileLog.d("GhostMode: Status request completed."));
    }

    public static void setOfflineForAllAccounts() {
        for (int account = 0; account < UserConfig.MAX_ACCOUNT_COUNT; account++) {
            if (UserConfig.getInstance(account).isClientActivated()) {
                performStatusRequest(account, true);
            }
        }
    }

    public static InterceptResult interceptRequest(TLObject object, RequestDelegate onCompleteOrig) {
        return interceptRequest(UserConfig.selectedAccount, object, onCompleteOrig);
    }

    public static InterceptResult interceptRequest(int account, TLObject object, RequestDelegate onCompleteOrig) {
        if (bypassed.remove(object)) {
            return InterceptResult.Proceed(onCompleteOrig);
        }
        Long dialogId = requestDialogs.remove(object);
        // Every request the client sends passes through here, so the cheapest possible
        // exit comes first: with no ghost switch on there is nothing below that could
        // change the outcome, and the instanceof chain plus the per-chat preference
        // reads are pure overhead on the hottest path in the app.
        if (!hasActiveGhostFeatures()
                && !app.nimarkogram.messenger.NimarkoConfig.keepChatsUnread
                && !AyuUnreadPreferences.anyChatOverrides()) {
            return InterceptResult.Proceed(onCompleteOrig);
        }
        if (dialogId == null) dialogId = extractDialogId(object);
        boolean readExcluded = dialogId != null && AyuGhostPreferences.isReadExcluded(account, dialogId);
        boolean typingExcluded = dialogId != null && AyuGhostPreferences.isTypingExcluded(account, dialogId);

        // Recording has its own switch; cancellation must clear an already-sent status.
        if (object instanceof TLRPC.TL_messages_setTyping || object instanceof TLRPC.TL_messages_setEncryptedTyping) {
            boolean hidden = ghostEnabled("ghostTyping", NimarkoConfig.ghostTyping);
            if (object instanceof TLRPC.TL_messages_setTyping typing) {
                boolean recording = typing.action instanceof TLRPC.TL_sendMessageRecordAudioAction
                        || typing.action instanceof TLRPC.TL_sendMessageRecordRoundAction
                        || typing.action instanceof TLRPC.TL_sendMessageRecordVideoAction;
                hidden = recording
                        ? ghostEnabled("ghostRecording", NimarkoConfig.ghostRecording)
                        : ghostEnabled("ghostTyping", NimarkoConfig.ghostTyping);
                if (typing.action instanceof TLRPC.TL_sendMessageCancelAction) hidden = false;
            } else if (!((TLRPC.TL_messages_setEncryptedTyping) object).typing) {
                hidden = false;
            }
            if (hidden && !typingExcluded) {
                if (onCompleteOrig != null) {
                    Utilities.stageQueue.postRunnable(() -> onCompleteOrig.run(new TLRPC.TL_boolTrue(), null));
                }
                return InterceptResult.Blocked(onCompleteOrig);
            }
        }

        // Unread mode: never tell the other side that the chat was read.
        final long unreadDialogId = dialogId == null ? 0 : dialogId;
        if (isReadReceiptRequest(object)
                && AyuUnreadPreferences.shouldSuppressRead(unreadDialogId)
                && !AyuUnreadPreferences.isForced(unreadDialogId)) {
            FileLog.d("UnreadMode: blocking read receipt and sending fake response.");
            sendFakeReadResponse(onCompleteOrig);
            return InterceptResult.Blocked(onCompleteOrig);
        }

        // Block read receipts if disabled
        final boolean ghostReads = ghostEnabled("ghostReadReceipts", app.nimarkogram.messenger.NimarkoConfig.ghostReadReceipts);
        if (ghostReads && object instanceof TLRPC.TL_messages_getMessagesViews views && views.increment) {
            if (!AyuState.getAllowReadPacket() && !readExcluded) {
                views.increment = false;
            }
        } else if (ghostReads && (isReadMessageRequest(object))) {
            // Everything is blocked, including the requests the client sends by itself.
            // Only explicitly bypassed ones go out: "mark as read" and, when the user
            // turns it on, read-after-send.
            if (!readExcluded && !AyuUnreadPreferences.isForced(unreadDialogId)) {
                FileLog.d("GhostMode: Blocking read status request and sending fake response.");
                sendFakeReadResponse(onCompleteOrig);
                return InterceptResult.Blocked(onCompleteOrig);
            }
        }
        if ((ghostEnabled("ghostStories", app.nimarkogram.messenger.NimarkoConfig.ghostStories)
                || ghostEnabled("hideStoryViews", app.nimarkogram.messenger.NimarkoConfig.hideStoryViews)
                || storyGhostSession) && isReadStoriesRequest(object)) {
            if (storyGhostSession || !readExcluded) {
                FileLog.d("GhostMode: Blocking story read request.");
                return InterceptResult.Blocked(onCompleteOrig);
            }
        }

        // Force offline if online status sending disabled
        if (ghostEnabled("ghostOnline", app.nimarkogram.messenger.NimarkoConfig.ghostOnline) && object instanceof TL_account.updateStatus updateStatus) {
            // Last line of defence: updateTimerProc already stops announcing presence
            // while ghost is on, but anything that still sends this request goes out as
            // "offline" instead of "online".
            FileLog.d("GhostMode: Forcing offline status in updateStatus request.");
            updateStatus.offline = true;
        }

        // Go offline after sending
        RequestDelegate effectiveOnComplete = handleOfflineAfterSend(account, object, onCompleteOrig);
        // Sending is not permission to read. Only an explicit opt-in and a
        // successful send may trigger the exception, on the originating account.
        if (ghostEnabled("ghostReadReceipts", NimarkoConfig.ghostReadReceipts)
                && ghostEnabled("ghostReadAfterSend", NimarkoConfig.ghostReadAfterSend)
                && extractPeerFromSendObject(object) != null) {
            final RequestDelegate delegate = effectiveOnComplete;
            final long ownerId = UserConfig.getInstance(account).getClientUserId();
            effectiveOnComplete = (response, error) -> {
                if (error == null && response != null && ownerId != 0
                        && UserConfig.getInstance(account).getClientUserId() == ownerId) {
                    handleReadAfterSend(account, object);
                }
                if (delegate != null) delegate.run(response, error);
            };
        }

        return InterceptResult.Proceed(effectiveOnComplete);
    }

    /** True when at least one ghost switch can change the outcome of a request. */
    private static boolean hasActiveGhostFeatures() {
        return ghostEnabled("ghostTyping", app.nimarkogram.messenger.NimarkoConfig.ghostTyping)
                || ghostEnabled("ghostRecording", app.nimarkogram.messenger.NimarkoConfig.ghostRecording)
                || ghostEnabled("ghostReadReceipts", app.nimarkogram.messenger.NimarkoConfig.ghostReadReceipts)
                || ghostEnabled("ghostStories", app.nimarkogram.messenger.NimarkoConfig.ghostStories)
                || ghostEnabled("hideStoryViews", app.nimarkogram.messenger.NimarkoConfig.hideStoryViews)
                || ghostEnabled("ghostOnline", app.nimarkogram.messenger.NimarkoConfig.ghostOnline)
                || ghostEnabled("ghostReadAfterSend", app.nimarkogram.messenger.NimarkoConfig.ghostReadAfterSend)
                || ghostEnabled("ghostOfflineAfterSend", app.nimarkogram.messenger.NimarkoConfig.ghostOfflineAfterSend)
                || storyGhostSession;
    }

    private static void handleReadAfterSend(int account, TLObject object) {
        if (ghostEnabled("ghostReadAfterSend", app.nimarkogram.messenger.NimarkoConfig.ghostReadAfterSend)
                && ghostEnabled("ghostReadReceipts", app.nimarkogram.messenger.NimarkoConfig.ghostReadReceipts)) {
            TLRPC.InputPeer peer = extractPeerFromSendObject(object);

            if (peer != null) {
                var dialogId = AyuGhostUtils.getDialogId(peer);
                if (AyuGhostPreferences.isReadExcluded(account, dialogId)
                        || AyuUnreadPreferences.shouldSuppressRead(dialogId == null ? 0 : dialogId)) {
                    return;
                }
                final long ownerId = UserConfig.getInstance(account).getClientUserId();
                MessagesStorage storage = MessagesStorage.getInstance(account);
                storage.getStorageQueue().postRunnable(() -> {
                    if (ownerId == 0 || UserConfig.getInstance(account).getClientUserId() != ownerId) return;
                    storage.getDialogMaxMessageId(dialogId, maxId -> {
                        if (maxId > 0
                                && ghostEnabled("ghostReadReceipts", NimarkoConfig.ghostReadReceipts)
                                && ghostEnabled("ghostReadAfterSend", NimarkoConfig.ghostReadAfterSend)
                                && UserConfig.getInstance(account).getClientUserId() == ownerId
                                && !AyuGhostPreferences.isReadExcluded(account, dialogId)) {
                            markReadOnServer(account, maxId, peer, true);
                        }
                    });
                });
            }
        }
    }

    private static RequestDelegate handleOfflineAfterSend(int account, TLObject object, RequestDelegate onCompleteOrig) {
        if ((!ghostEnabled("ghostOnline", NimarkoConfig.ghostOnline)
                && !ghostEnabled("ghostOfflineAfterSend", NimarkoConfig.ghostOfflineAfterSend))
                || !isMessageSendRequest(object)) {
            return onCompleteOrig;
        }
        final long ownerId = UserConfig.getInstance(account).getClientUserId();
        return (response, error) -> {
            if (error == null && response != null && ownerId != 0
                    && UserConfig.getInstance(account).getClientUserId() == ownerId
                    && (ghostEnabled("ghostOnline", NimarkoConfig.ghostOnline)
                            || ghostEnabled("ghostOfflineAfterSend", NimarkoConfig.ghostOfflineAfterSend))) {
                performStatusRequest(account, true);
            }
            if (onCompleteOrig != null) {
                onCompleteOrig.run(response, error);
            }
        };
    }

    private static Long extractDialogId(TLObject object) {
        if (object instanceof TLRPC.TL_messages_setTyping obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLRPC.TL_messages_setEncryptedTyping obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLRPC.TL_messages_readHistory obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLRPC.TL_messages_readEncryptedHistory obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLRPC.TL_messages_readDiscussion obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLRPC.TL_messages_sendMessage obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLRPC.TL_messages_sendMedia obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLRPC.TL_messages_sendMultiMedia obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TL_stories.TL_stories_readStories obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TL_stories.TL_stories_incrementStoryViews obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLRPC.TL_channels_readHistory obj) {
            return getDialogId(obj.channel);
        } else if (object instanceof TLRPC.TL_channels_readMessageContents obj) {
            return getDialogId(obj.channel);
        } else if (object instanceof TLRPC.TL_messages_getMessagesViews obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLRPC.TL_messages_readSavedHistory obj) {
            return getDialogId(obj.parent_peer);
        }
        return null;
    }

    private static void sendFakeReadResponse(RequestDelegate onCompleteOrig) {
        var fakeRes = new TLRPC.TL_messages_affectedMessages();
        fakeRes.pts = -1;
        fakeRes.pts_count = 0;
        Utilities.stageQueue.postRunnable(() -> {
            try {
                if (onCompleteOrig != null) {
                    onCompleteOrig.run(fakeRes, null);
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
        });
    }

    private static TLRPC.InputPeer extractPeerFromSendObject(TLObject object) {
        if (object instanceof TLRPC.TL_messages_sendMessage) {
            return ((TLRPC.TL_messages_sendMessage) object).peer;
        } else if (object instanceof TLRPC.TL_messages_sendMedia) {
            return ((TLRPC.TL_messages_sendMedia) object).peer;
        } else if (object instanceof TLRPC.TL_messages_sendMultiMedia) {
            return ((TLRPC.TL_messages_sendMultiMedia) object).peer;
        }
        return null;
    }

    private static boolean isReadMessageRequest(TLObject object) {
        return object instanceof TLRPC.TL_messages_readHistory ||
                object instanceof TLRPC.TL_messages_readEncryptedHistory ||
                object instanceof TLRPC.TL_messages_readDiscussion ||
                object instanceof TLRPC.TL_messages_readMessageContents ||
                object instanceof TLRPC.TL_channels_readMessageContents ||
                object instanceof TLRPC.TL_channels_readHistory ||
                object instanceof TLRPC.TL_messages_readSavedHistory ||
                object instanceof TLRPC.TL_messages_getMessagesViews obj && obj.increment;
    }

    /** Read receipts only; message views are a different thing and stay untouched. */
    private static boolean isReadReceiptRequest(TLObject object) {
        return object instanceof TLRPC.TL_messages_readHistory ||
                object instanceof TLRPC.TL_messages_readEncryptedHistory ||
                object instanceof TLRPC.TL_messages_readDiscussion ||
                object instanceof TLRPC.TL_messages_readMessageContents ||
                object instanceof TLRPC.TL_channels_readMessageContents ||
                object instanceof TLRPC.TL_channels_readHistory ||
                object instanceof TLRPC.TL_messages_readSavedHistory;
    }

    private static boolean isReadStoriesRequest(TLObject object) {
        return object instanceof TL_stories.TL_stories_readStories ||
                object instanceof TL_stories.TL_stories_incrementStoryViews;
    }

    private static boolean isMessageSendRequest(TLObject object) {
        return object instanceof TLRPC.TL_messages_sendMessage ||
                object instanceof TLRPC.TL_messages_sendMedia ||
                object instanceof TLRPC.TL_messages_sendMultiMedia ||
                object instanceof TLRPC.TL_messages_forwardMessages ||
                object instanceof TLRPC.TL_messages_sendInlineBotResult ||
                object instanceof TLRPC.TL_messages_sendEncrypted ||
                object instanceof TLRPC.TL_messages_sendEncryptedFile ||
                object instanceof TLRPC.TL_messages_sendEncryptedMultiMedia ||
                object instanceof TLRPC.TL_messages_sendEncryptedService;
    }

    public record InterceptResult(boolean blockRequest, RequestDelegate effectiveOnComplete) {

        public static InterceptResult Blocked(RequestDelegate originalOnComplete) {
                return new InterceptResult(true, originalOnComplete);
            }

            public static InterceptResult Proceed(RequestDelegate effectiveOnComplete) {
                return new InterceptResult(false, effectiveOnComplete);
            }
        }
}
