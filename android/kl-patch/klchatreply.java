import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

/** 3.0.61: notification-shade direct reply receiver.
 *  The chat notification's RemoteInput action fires this
 *  broadcast; klchat sends the text to the same
 *  conversation and re-posts the notification with the
 *  result. Exported=false in the manifest: only our own
 *  PendingIntent (system-delivered) can trigger it. */
public final class klchatreply extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        try {
            if (intent == null) return;
            Bundle results = RemoteInput
                    .getResultsFromIntent(intent);
            CharSequence text = results == null ? null
                    : results.getCharSequence(
                            "klchat_reply_text");
            if (text == null
                    || text.toString().trim().length() == 0)
                return;
            klchat.replyFromNotify(ctx,
                    intent.getStringExtra("klchat_kind"),
                    intent.getStringExtra("klchat_peer"),
                    intent.getStringExtra("klchat_nick"),
                    text.toString(),
                    intent.getIntExtra("klchat_notify_id", 0),
                    intent.getLongExtra("klchat_msg_id", 0L));
        } catch (Throwable ignored) {}
    }
}
