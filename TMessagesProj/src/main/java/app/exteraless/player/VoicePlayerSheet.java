package app.exteraless.player;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;

import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.BottomSheet;

final class VoicePlayerSheet extends BottomSheet implements NotificationCenter.NotificationCenterDelegate {
    private final MediaController media = MediaController.getInstance();
    private final MessageObject voice;
    private final SeekBar position;
    private final Button play;
    private boolean seeking;

    VoicePlayerSheet(Context context, BaseFragment fragment, MessageObject voice) {
        super(context, false, fragment.getResourceProvider());
        this.voice = voice;
        setTitle(voice.getMusicAuthor() + " · " + voice.getMusicTitle());

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), 0, dp(16), dp(12));
        position = new SeekBar(context);
        position.setMax(1000);
        position.setContentDescription(getString(R.string.OEPlayerSeek));
        position.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && !seeking && active()) {
                    media.seekToProgress(voice, progress / 1000f);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
                seeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
                seeking = false;
                if (active()) {
                    media.seekToProgress(voice, bar.getProgress() / 1000f);
                }
            }
        });
        content.addView(position);

        play = new Button(context);
        play.setOnClickListener(v -> {
            if (active()) {
                if (media.isMessagePaused()) {
                    media.playMessage(voice);
                } else {
                    media.pauseMessage(voice);
                }
            }
        });
        content.addView(play);

        Button showInChat = new Button(context);
        showInChat.setText(R.string.ShowInChat);
        showInChat.setOnClickListener(v -> {
            dismiss();
            Md3Player.openPlayingMessage(fragment, voice);
        });
        content.addView(showInChat);
        setCustomView(content);
        updateControls();
    }

    private boolean active() {
        return media.isPlayingMessage(voice);
    }

    private void updateControls() {
        boolean active = active();
        play.setEnabled(active);
        play.setText(media.isMessagePaused() ? R.string.AccActionPlay : R.string.AccActionPause);
        position.setEnabled(active);
        if (!seeking && active) {
            position.setProgress(Math.round(media.getPlayingMessageObject().audioProgress * 1000));
        }
    }

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        NotificationCenter nc = NotificationCenter.getInstance(voice.currentAccount);
        nc.addObserver(this, NotificationCenter.messagePlayingProgressDidChanged);
        nc.addObserver(this, NotificationCenter.messagePlayingPlayStateChanged);
        nc.addObserver(this, NotificationCenter.messagePlayingDidReset);
        nc.addObserver(this, NotificationCenter.messagePlayingDidStart);
        updateControls();
    }

    @Override
    public void onDetachedFromWindow() {
        NotificationCenter nc = NotificationCenter.getInstance(voice.currentAccount);
        nc.removeObserver(this, NotificationCenter.messagePlayingProgressDidChanged);
        nc.removeObserver(this, NotificationCenter.messagePlayingPlayStateChanged);
        nc.removeObserver(this, NotificationCenter.messagePlayingDidReset);
        nc.removeObserver(this, NotificationCenter.messagePlayingDidStart);
        super.onDetachedFromWindow();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        updateControls();
    }
}
