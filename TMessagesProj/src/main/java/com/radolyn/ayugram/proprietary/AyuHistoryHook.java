package com.radolyn.ayugram.proprietary;

import android.text.TextUtils;
import android.util.Pair;
import android.util.SparseArray;

import androidx.collection.LongSparseArray;

import com.radolyn.ayugram.database.entities.DeletedMessageFull;
import com.radolyn.ayugram.database.entities.DeletedMessageReaction;
import com.radolyn.ayugram.messages.AyuMessagesController;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.TLRPC.MessageReplyHeader;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public abstract class AyuHistoryHook {

    public static boolean shouldMergeHistoryPage(int displayMode, int loadMode) {
        return displayMode == loadMode && (displayMode == org.telegram.ui.ChatActivity.MODE_DEFAULT
                || displayMode == org.telegram.ui.ChatActivity.MODE_SAVED);
    }

    /** Merge the archive before the page is rendered, rather than simulating new arrivals. */
    public static void mergeLoadAsync(int account, long dialogId, long topicId, boolean topic,
            boolean thread, int loadType, int anchor, int count, ArrayList<MessageObject> page,
            java.util.function.Consumer<ArrayList<MessageObject>> callback) {
        final long owner = UserConfig.getInstance(account).getClientUserId();
        MessagesStorage.getInstance(account).getStorageQueue().postRunnable(() -> {
            ArrayList<MessageObject> merged = new ArrayList<>(page);
            try {
                if (UserConfig.getInstance(account).getClientUserId() == owner
                        && !com.radolyn.ayugram.messages.AyuDeletedDialogs.isSuppressed(account, dialogId)) {
                    long start = 0, end = Integer.MAX_VALUE;
                    if (!page.isEmpty()) {
                        Pair<Integer, Integer> bounds = getMinAndMaxIds(page);
                        start = Math.max(0, bounds.first);
                        end = bounds.second;
                        if (anchor == 0 && (loadType == 0 || loadType == 2)) end = Integer.MAX_VALUE;
                        if (loadType == 0 && page.size() < count) start = 0;
                    } else if (anchor > 0) {
                        if (loadType == 1) start = (long) anchor + 1;
                        else end = (long) anchor - 1;
                    }
                    AyuMessagesController archive = AyuMessagesController.getInstance();
                    List<DeletedMessageFull> saved = thread
                            ? archive.getThreadMessages(owner, dialogId, topicId, start, end, Math.max(200, count))
                            : topic && topicId != 0
                            ? archive.getTopicMessages(owner, dialogId, topicId, start, end, Math.max(200, count))
                            : archive.getMessages(owner, dialogId, start, end, Math.max(200, count));
                    HashSet<Integer> ids = new HashSet<>();
                    for (MessageObject object : page) ids.add(object.getId());
                    for (DeletedMessageFull full : saved) {
                        if (!hasContent(full) || !ids.add(full.message.messageId)) continue;
                        TLRPC.TL_message message = map(full, account);
                        merged.add(createMessageObject(account, message, null, null, MessagesController.getInstance(account)));
                    }
                    merged.sort(AyuHistoryHook::doHook_compareMessages);
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
            AndroidUtilities.runOnUIThread(() -> {
                if (UserConfig.getInstance(account).getClientUserId() == owner) callback.accept(merged);
            });
        });
    }

    public static void doHookAsync(int currentAccount, long startId, long endId, long dialogId, int limit, long topicId, int loadType, boolean isChannelComment, long threadMessageId, boolean isTopic) {
        if (com.radolyn.ayugram.messages.AyuDeletedDialogs.isSuppressed(currentAccount, dialogId)) return;
        final long owner = UserConfig.getInstance(currentAccount).getClientUserId();
        MessagesStorage storage = MessagesStorage.getInstance(currentAccount);
        MessagesController messagesController = MessagesController.getInstance(currentAccount);
        storage.getStorageQueue().postRunnable(() -> {
            try {
                if (UserConfig.getInstance(currentAccount).getClientUserId() != owner) return;
                doHookInternal(currentAccount, messagesController, storage, startId, endId, dialogId, limit, topicId, loadType, isChannelComment, threadMessageId, isTopic);
            } catch (Throwable t) {
                android.util.Log.e("AyuDebug", "doHook failed d=" + dialogId, t);
            }
        });
    }

    private static void doHookInternal(int currentAccount, MessagesController messagesController, MessagesStorage storage, long startId, long endId, long dialogId, int limit, long topicId, int loadType, boolean isChannelComment, long threadMessageId, boolean isTopic) {
        {
            long clientUserId = UserConfig.getInstance(currentAccount).clientUserId;
            AyuMessagesController ayuController = AyuMessagesController.getInstance();
            LongSparseArray<TLRPC.TL_message> messagesById = new LongSparseArray<>();
            LongSparseArray<TLRPC.TL_message> replyMessagesById = new LongSparseArray<>();
            Set<Long> groupIds = new HashSet<>();
            Set<Integer> replyIds = new HashSet<>();
            List<DeletedMessageFull> deletedMessages;

            if (isChannelComment) {
                deletedMessages = ayuController.getThreadMessages(clientUserId, dialogId, threadMessageId, startId, endId, limit);
            } else if (isTopic && topicId != 0) {
                deletedMessages = ayuController.getTopicMessages(clientUserId, dialogId, topicId, startId, endId, limit);
            } else {
                deletedMessages = ayuController.getMessages(clientUserId, dialogId, startId, endId, limit);
            }

            android.util.Log.i("AyuDebug", "doHook: d=" + dialogId + " range=[" + startId + "," + endId + "] topic=" + topicId + " found=" + deletedMessages.size());

            if (deletedMessages.isEmpty()) {
                return;
            }

            ArrayList<Long> usersToLoad = new ArrayList<>();
            ArrayList<Long> chatsToLoad = new ArrayList<>();
            for (DeletedMessageFull deletedMessageFull : deletedMessages) {
                if (hasContent(deletedMessageFull)) {
                    TLRPC.TL_message mappedMessage = map(deletedMessageFull, currentAccount);
                    long groupId = mappedMessage.grouped_id;
                    if (groupId != 0) {
                        groupIds.add(groupId);
                    }
                    MessageReplyHeader replyHeader = mappedMessage.reply_to;
                    if (replyHeader != null) {
                        replyIds.add(replyHeader.reply_to_msg_id);
                    }

                    messagesById.put(mappedMessage.id, mappedMessage);
                    MessagesStorage.addUsersAndChatsFromMessage(mappedMessage, usersToLoad, chatsToLoad, null);
                }
            }

            ArrayList<Long> uniqueGroupIds = new ArrayList<>(groupIds);
            for (DeletedMessageFull groupedMessageFull : ayuController.getMessagesGroupedIn(clientUserId, dialogId, uniqueGroupIds)) {
                if (hasContent(groupedMessageFull)) {
                    if (groupedMessageFull.message.messageId >= startId
                            && groupedMessageFull.message.messageId <= endId
                            && !messagesById.containsKey(groupedMessageFull.message.messageId)) {
                        TLRPC.TL_message mappedMessage = map(groupedMessageFull, currentAccount);
                        MessageReplyHeader replyHeader = mappedMessage.reply_to;
                        if (replyHeader != null) {
                            replyIds.add(replyHeader.reply_to_msg_id);
                        }
                        messagesById.put(mappedMessage.id, mappedMessage);
                        MessagesStorage.addUsersAndChatsFromMessage(mappedMessage, usersToLoad, chatsToLoad, null);
                    }
                }
            }

            ArrayList<Integer> uniqueReplyIds = new ArrayList<>(replyIds);
            for (DeletedMessageFull replyMessageFull : ayuController.getMessagesByIds(clientUserId, dialogId, uniqueReplyIds)) {
                if (hasContent(replyMessageFull)) {
                    if (!messagesById.containsKey(replyMessageFull.message.messageId)) {
                        TLRPC.TL_message mappedMessage = map(replyMessageFull, currentAccount);
                        replyMessagesById.put(mappedMessage.id, mappedMessage);
                        MessagesStorage.addUsersAndChatsFromMessage(mappedMessage, usersToLoad, chatsToLoad, null);
                    }
                }
            }

            ArrayList<TLRPC.User> fetchedUsers = new ArrayList<>();
            ArrayList<TLRPC.Chat> fetchedChats = new ArrayList<>();
            try {
                if (!usersToLoad.isEmpty()) {
                    ArrayList<Long> missingUserIds = new ArrayList<>();
                    for (Long userId : usersToLoad) {
                        TLRPC.User user = messagesController.getUser(userId);
                        if (user != null) {
                            fetchedUsers.add(user);
                        } else {
                            missingUserIds.add(userId);
                        }
                    }
                    if (!missingUserIds.isEmpty()) {
                        storage.getUsersInternal(missingUserIds, fetchedUsers);
                    }
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
            try {
                if (!chatsToLoad.isEmpty()) {
                    ArrayList<Long> missingChatIds = new ArrayList<>();
                    for (Long chatId : chatsToLoad) {
                        TLRPC.Chat chat = messagesController.getChat(chatId);
                        if (chat != null) {
                            fetchedChats.add(chat);
                        } else {
                            missingChatIds.add(chatId);
                        }
                    }
                    if (!missingChatIds.isEmpty()) {
                        storage.getChatsInternal(TextUtils.join(",", missingChatIds), fetchedChats);
                    }
                }
            } catch (Exception e) {
                FileLog.e(e);
            }

            LongSparseArray<TLRPC.User> usersById = new LongSparseArray<>();
            LongSparseArray<TLRPC.Chat> chatsById = new LongSparseArray<>();
            for (TLRPC.User user : fetchedUsers) {
                usersById.put(user.id, user);
            }
            for (TLRPC.Chat chat : fetchedChats) {
                chatsById.put(chat.id, chat);
            }

            Comparator<MessageObject> messageComparator = AyuHistoryHook::doHook_compareMessages;
            if (loadType == 1) {
                messageComparator = messageComparator.reversed();
            }

            final ArrayList<MessageObject> messageObjects = new ArrayList<>();
            for (int i = 0; i < messagesById.size(); i++) {
                messageObjects.add(createMessageObject(currentAccount, messagesById.get(messagesById.keyAt(i)), usersById, chatsById, messagesController));
            }

            SparseArray<MessageObject> indexById = new SparseArray<>(messageObjects.size());
            for (MessageObject messageObj : messageObjects) {
                indexById.put(messageObj.getId(), messageObj);
            }
            for (int i = 0; i < replyMessagesById.size(); i++) {
                int replyId = (int) replyMessagesById.keyAt(i);
                if (indexById.get(replyId) == null) {
                    indexById.put(replyId, createMessageObject(currentAccount,
                            replyMessagesById.valueAt(i), usersById, chatsById, messagesController));
                }
            }
            for (int idx = 0; idx < messageObjects.size(); idx++) {
                MessageObject messageObj = messageObjects.get(idx);
                if (messageObj.messageOwner.reply_to != null) {
                    int replyId = messageObj.messageOwner.reply_to.reply_to_msg_id;
                    MessageObject candidate = indexById.get(replyId);
                    if (candidate != null) {
                        messageObj.messageOwner.replyMessage = candidate.messageOwner;
                        messageObj.replyMessageObject = candidate;
                    }
                }
            }

            messageObjects.sort(messageComparator);

            android.util.Log.i("AyuDebug", "doHook: mapped=" + messageObjects.size() + " d=" + dialogId + ", posting didReceiveNewMessages");

            AndroidUtilities.runOnUIThread(() -> {
                if (UserConfig.getInstance(currentAccount).getClientUserId() != clientUserId
                        || com.radolyn.ayugram.messages.AyuDeletedDialogs.isSuppressed(currentAccount, dialogId)) return;
                // MessagesController.getInstance(currentAccount).updateInterfaceWithMessages(dialogId, messageObjects, 0);
                NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.didReceiveNewMessages, dialogId, messageObjects, false, 0);
                NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.replyMessagesDidLoad, dialogId, messageObjects, null);
            });
        }
    }

    public static Pair<Integer, Integer> getMinAndMaxIds(ArrayList<MessageObject> messages) {
        int minId = ConnectionsManager.DEFAULT_DATACENTER_ID;
        int maxId = Integer.MIN_VALUE;
        for (MessageObject messageObj : messages) {
            if (!messageObj.isSending()) {
                int messageId = messageObj.getId();
                if (messageId < minId) {
                    minId = messageId;
                }
                if (messageId > maxId) {
                    maxId = messageId;
                }
            }
        }
        return new Pair<>(minId, maxId);
    }

    private static int doHook_compareMessages(MessageObject a, MessageObject b) {
        int aId = a.getId();
        int bId = b.getId();
        int aDate = a.messageOwner.date;
        int bDate = b.messageOwner.date;
        if (aId > 0 && bId > 0) {
            return Integer.compare(bId, aId);
        } else if (aId >= 0 || bId >= 0) {
            return Integer.compare(bDate, aDate);
        } else {
            if (aDate != bDate) {
                return Integer.compare(bDate, aDate);
            } else {
                return Integer.compare(aId, bId);
            }
        }
    }

    public static TLRPC.TL_message map(DeletedMessageFull deletedMessageFull, int accountId) {
        TLRPC.Reaction reaction;
        TLRPC.TL_message tlMessage = new TLRPC.TL_message();
        AyuMessageUtils.map(deletedMessageFull.message, tlMessage, accountId);
        List<DeletedMessageReaction> reactionsList = deletedMessageFull.reactions;
        if (reactionsList != null && !reactionsList.isEmpty()) {
            tlMessage.reactions = new TLRPC.TL_messageReactions();
            int orderIndex = 0;
            for (DeletedMessageReaction deletedMessageReaction : deletedMessageFull.reactions) {
                TLRPC.TL_reactionCount reactionCount = new TLRPC.TL_reactionCount();
                reactionCount.count = deletedMessageReaction.count;
                reactionCount.chosen = deletedMessageReaction.selfSelected;
                orderIndex++;
                reactionCount.chosen_order = orderIndex;
                if (deletedMessageReaction.isCustom) {
                    var customEmoji = new TLRPC.TL_reactionCustomEmoji();
                    customEmoji.document_id = deletedMessageReaction.documentId;
                    reaction = customEmoji;
                } else {
                    var emoji = new TLRPC.TL_reactionEmoji();
                    emoji.emoticon = deletedMessageReaction.emoticon;
                    reaction = emoji;
                }
                reactionCount.reaction = reaction;
                tlMessage.reactions.results.add(reactionCount);
            }
        }
        tlMessage.ayuDeleted = true;
        AyuMessageUtils.mapMedia(deletedMessageFull.message, tlMessage, accountId);
        if ((tlMessage.flags & TLRPC.MESSAGE_FLAG_HAS_MEDIA) != 0 && tlMessage.media == null) {
            // The media was never downloaded, or an older build failed to copy it before
            // the message disappeared. Keep the text and say plainly that the file is gone
            // instead of drawing an empty bubble.
            tlMessage.flags &= ~TLRPC.MESSAGE_FLAG_HAS_MEDIA;
            if (TextUtils.isEmpty(tlMessage.message)) {
                tlMessage.message = LocaleController.getString(R.string.NM_Ayu_MediaMissing);
            }
        }
        return tlMessage;
    }

    private static MessageObject createMessageObject(int currentAccount, TLRPC.TL_message message, LongSparseArray<TLRPC.User> usersById, LongSparseArray<TLRPC.Chat> chatsById, MessagesController messagesController) {
        // Restored rows can arrive without a sender: private chats often store no
        // from_id on the wire, and then the cell has no avatar to draw.
        if (message.from_id == null && message.peer_id instanceof TLRPC.TL_peerUser) {
            long self = UserConfig.getInstance(currentAccount).getClientUserId();
            long sender = message.out ? self : message.peer_id.user_id;
            if (sender != 0) {
                TLRPC.TL_peerUser peer = new TLRPC.TL_peerUser();
                peer.user_id = sender;
                message.from_id = peer;
            }
        }
        android.util.Log.d("AyuAvatar", "restore fromId="
                + (message.from_id == null ? "null" : MessageObject.getPeerId(message.from_id))
                + " peer=" + MessageObject.getPeerId(message.peer_id)
                + " out=" + message.out);
        MessageObject messageObj = new MessageObject(currentAccount, message, usersById, chatsById, false, true);
        messageObj.setIsRead();
        messageObj.setContentIsRead();
        return messageObj;
    }

    public static boolean hasContent(DeletedMessageFull messageFull) {
        return messageFull != null && messageFull.message != null && (!TextUtils.isEmpty(messageFull.message.text) || !TextUtils.isEmpty(messageFull.message.mediaPath) || messageFull.message.documentSerialized != null);
    }
}
