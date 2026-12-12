package app.nimarkogram.messenger.features;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import com.radolyn.ayugram.messages.AyuSpyController;

public final class MessageTools {
    public static void showTimes(BaseFragment fragment, MessageObject message) {
        Utilities.globalQueue.postRunnable(() -> {
            int read = AyuSpyController.getReadDate(message);
            int played = AyuSpyController.getContentsReadDate(message);
            StringBuilder text = new StringBuilder();
            if (read > 0) text.append(LocaleController.formatString(R.string.LX_Read, AyuSpyController.formatPlayedDate(read)));
            if (played > 0) { if (text.length() > 0) text.append('\n'); text.append(LocaleController.formatString(R.string.LX_Played, AyuSpyController.formatPlayedDate(played))); }
            AndroidUtilities.runOnUIThread(() -> {
                if (fragment.getParentActivity() == null) return;
                fragment.showDialog(new AlertDialog.Builder(fragment.getParentActivity())
                        .setTitle(LocaleController.getString(R.string.LX_LocalTimes))
                        .setMessage(text.length() == 0 ? LocaleController.getString(R.string.LX_NoTimes) : text.toString())
                        .setPositiveButton(LocaleController.getString(R.string.OK), null).create());
            });
        });
    }
    private MessageTools() { }
}
