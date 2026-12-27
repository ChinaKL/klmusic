// NOTE: no package decl on purpose -- compiled in root
// package (needs bp/klchatpage root classes), smali
// descriptor renamed to com.klmusic.app.klchatpagehost
// at injection. Thin host for the settings chat entry;
// the bottom-nav chat tab embeds klchatpage in-page
// instead of starting this activity.
import android.content.Intent;
import android.os.Bundle;

/** Host activity for klchatpage (settings chat entry).
 *  Intent extra "klchat_tab": 0 public room, 1 friends,
 *  2 temp. Notification taps add klchat_kind/peer/nick
 *  and land directly in that conversation (3.0.47).
 *  Back is offered to the page first. */
public final class klchatpagehost extends bp {
    private klchatpage page;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        // Window bg + status-bar icons follow the in-app
        // theme before the page builds (klchatpage re-applies
        // the same values in host mode). See kltheme.
        com.klmusic.app.kltheme.applyWindow(this,
                com.klmusic.app.kltheme.isDark(this));
        int tab = getIntent() != null
                ? getIntent().getIntExtra("klchat_tab", 0)
                : 0;
        page = new klchatpage(this, false, tab,
                new Runnable() {
            public void run() { finish(); }
        });
        setContentView(page);
        openFromIntent(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        openFromIntent(intent);
    }

    private void openFromIntent(final Intent intent) {
        if (intent == null || page == null) return;
        final String kind =
                intent.getStringExtra("klchat_kind");
        if (kind == null || kind.length() == 0) return;
        final String peer =
                intent.getStringExtra("klchat_peer");
        final String nick =
                intent.getStringExtra("klchat_nick");
        // Post so the page is attached first.
        page.post(new Runnable() {
            public void run() {
                page.openFromNotify(kind, peer, nick);
            }
        });
    }

    @Override public void onBackPressed() {
        if (page != null && page.handleBack()) return;
        super.onBackPressed();
    }
}
