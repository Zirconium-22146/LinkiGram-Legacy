package app.exteraless.player;

import android.content.Context;
import android.os.Bundle;

import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessageObject;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.LaunchActivity;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AudioPlayerAlert;
import org.telegram.ui.Components.Forum.ForumUtilities;

import app.nimarkogram.messenger.NimarkoConfig;

public final class Md3Player {

    private Md3Player() {
    }

    public static boolean enabled() {
        return NimarkoConfig.md3Player() || app.nimarkogram.messenger.appearance.LinkiGramYouTheme.isEnabled();
    }

    public static boolean miniEnabled() {
        return NimarkoConfig.md3MiniPlayer() || app.nimarkogram.messenger.appearance.LinkiGramYouTheme.isEnabled();
    }

    private static boolean handles(MessageObject messageObject) {
        return enabled() && messageObject != null && messageObject.isMusic();
    }

    public static BottomSheet create(Context context, Theme.ResourcesProvider resourcesProvider) {
        MessageObject current = MediaController.getInstance().getPlayingMessageObject();
        if (handles(current)) {
            if (PlayerSheet.instance != null) {
                PlayerSheet.instance.dismissImmediately();
            }
            return new PlayerSheet(context, resourcesProvider);
        }
        return new AudioPlayerAlert(context, resourcesProvider);
    }

    public static void open(BaseFragment fragment, PlayerMiniView source) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        MessageObject messageObject = MediaController.getInstance().getPlayingMessageObject();
        if (messageObject == null) {
            return;
        }
        if (messageObject.isRoundVideo()) {
            openPlayingMessage(fragment, messageObject);
            return;
        }
        BottomSheet sheet = messageObject.isVoice()
                ? new VoicePlayerSheet(fragment.getParentActivity(), fragment, messageObject)
                : create(fragment.getParentActivity(), fragment.getResourceProvider());
        if (sheet instanceof PlayerSheet && source != null && source.canTransition()) {
            ((PlayerSheet) sheet).setTransitionSource(source);
        }
        fragment.showDialog(sheet);
    }

    public static void openPlayingMessage(BaseFragment fragment, MessageObject message) {
        if (fragment.getCurrentAccount() != message.currentAccount) {
            LaunchActivity activity = LaunchActivity.instance;
            if (activity == null) {
                return;
            }
            activity.switchToAccount(message.currentAccount, true);
            fragment = LaunchActivity.getSafeLastFragment();
            if (fragment == null || fragment.getCurrentAccount() != message.currentAccount) {
                return;
            }
        }

        long dialogId = message.getDialogId();
        MessagesController controller = MessagesController.getInstance(message.currentAccount);
        long topicId = controller.isForum(dialogId)
                ? MessageObject.getTopicId(message.currentAccount, message.messageOwner, true) : 0;
        if (fragment instanceof ChatActivity chat && chat.getDialogId() == dialogId
                && (topicId == 0 || chat.getTopicId() == topicId)) {
            chat.scrollToMessageId(message.getId(), 0, false, 0, true, 0);
            return;
        }
        if (topicId != 0) {
            var topic = controller.getTopicsController().findTopic(-dialogId, topicId);
            if (topic != null) {
                ForumUtilities.openTopic(fragment, -dialogId, topic, message.getId());
                return;
            }
        }
        if (DialogObject.isEncryptedDialog(dialogId)) {
            Bundle args = new Bundle();
            args.putInt("enc_id", DialogObject.getEncryptedChatId(dialogId));
            args.putInt("message_id", message.getId());
            fragment.presentFragment(new ChatActivity(args));
        } else {
            fragment.presentFragment(ChatActivity.of(dialogId, message.getId()));
        }
    }

    public static boolean hidesContextPlayer(BaseFragment fragment, MessageObject messageObject) {
        if (!miniEnabled() || fragment == null || messageObject == null || !messageObject.isMusic()) {
            return false;
        }
        Bundle args = fragment.getArguments();
        return args != null && args.getBoolean("hasMainTabs", false);
    }
}
