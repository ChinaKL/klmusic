import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.Base64;
import java.util.Locale;

/** Contact-author mail: always a real mail app, never QQ chat.
 *  The old notice uri handler extracted digits from any value and built
 *  an mqqwpa chat link, so a mailto value opened QQ messaging.
 *  This intercepts mailto: first, picks the mail app matching the
 *  recipient domain when installed, else a system chooser with QQ/TIM
 *  chat components excluded. */
public final class klmail {
    private klmail() {}

    // Soft-fix B: exact domain or real subdomain only; plain
    // endsWith also matched lookalikes ("evilqq.com", "notgmail.com").
    private static boolean domainIs(String domain, String base) {
        return domain.equals(base) || domain.endsWith("." + base);
    }
    private static String[] candidates(String domain) {
        if (domainIs(domain, "qq.com") || domainIs(domain, "foxmail.com"))
            return new String[]{"com.tencent.androidqqmail", "com.tencent.qqmail"};
        if (domainIs(domain, "163.com") || domainIs(domain, "126.com") || domainIs(domain, "yeah.net"))
            return new String[]{"com.netease.mail", "com.netease.mobimail", "com.netease.mail163"};
        if (domainIs(domain, "gmail.com") || domainIs(domain, "googlemail.com"))
            return new String[]{"com.google.android.gm"};
        if (domainIs(domain, "outlook.com") || domainIs(domain, "hotmail.com") || domainIs(domain, "live.com"))
            return new String[]{"com.microsoft.office.outlook"};
        if (domainIs(domain, "yahoo.com") || domainIs(domain, "yahoo.cn"))
            return new String[]{"com.yahoo.mobile.client.android.mail"};
        if (domainIs(domain, "icloud.com") || domainIs(domain, "me.com"))
            return new String[]{"com.apple.android.mail"};
        return new String[0];
    }

    private static Intent compose(String addr, String subject, String body) {
        Intent i = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + addr));
        i.putExtra(Intent.EXTRA_EMAIL, new String[]{addr});
        if (subject != null && subject.length() > 0) i.putExtra(Intent.EXTRA_SUBJECT, subject);
        if (body != null && body.length() > 0) i.putExtra(Intent.EXTRA_TEXT, body);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }

    private static boolean isChat(String pkg) {
        return "com.tencent.mobileqq".equals(pkg) || "com.tencent.tim".equals(pkg)
            || "com.tencent.qqlite".equals(pkg);
    }

    /** 3.0.3 item 36: notice "uri" action target whitelist.
     *  Pure 5-12 digit value = QQ number -> QQ profile card
     *  (user rule: mqqapi card, not chat, not mail). Anything
     *  else must carry an allow-listed scheme; previously the
     *  host extracted digits from ANY value (a URL containing
     *  digits was hijacked to QQ) and opened arbitrary schemes
     *  (intent/file/javascript...). Returns null = refuse. */
    public static String uriTarget(String value) {
        if (value == null) return null;
        String v = value.trim();
        if (v.length() == 0) return null;
        boolean digits = true;
        for (int i = 0; i < v.length(); i++) {
            char ch = v.charAt(i);
            if (ch < '0' || ch > '9') { digits = false; break; }
        }
        if (digits) {
            if (v.length() >= 5 && v.length() <= 12)
                return "mqqapi://card/show_pslcard?src_type=internal"
                        + "&version=1&uin=" + v
                        + "&source=sharecard";
            return null;
        }
        String low = v.toLowerCase(Locale.ROOT);
        String[] ok = {"https://", "http://", "mqqapi://", "mqqwpa://",
                "tel:", "mailto:"};
        for (String prefix : ok)
            if (low.startsWith(prefix)) return v;
        return null;
    }
    /** Notice "browser" action: http/https only. */
    public static String browserTarget(String value) {
        if (value == null) return null;
        String v = value.trim();
        String low = v.toLowerCase(Locale.ROOT);
        if (low.startsWith("https://") || low.startsWith("http://"))
            return v;
        return null;
    }

    /** Returns true if value was a mailto: and was handled (or reported). */
    public static boolean open(Context ctx, String value) {
        if (value == null) return false;
        String v = value.trim();
        if (!v.toLowerCase(Locale.ROOT).startsWith("mailto:")) return false;
        Uri uri = Uri.parse(v);
        String addr = uri.getSchemeSpecificPart();
        if (addr != null) {
            int q = addr.indexOf('?');
            if (q >= 0) addr = addr.substring(0, q);
            addr = Uri.decode(addr).trim();
        }
        // No @ means the announcement stores the address base64-encoded
        // (not plaintext); decode it here. Plaintext mailto still works.
        if (addr != null && addr.indexOf('@') < 0) {
            try {
                addr = new String(Base64.getDecoder().decode(addr), "UTF-8").trim();
            } catch (Exception e) {
                addr = null;
            }
        }
        if (addr == null || addr.indexOf('@') <= 0) {
            Toast.makeText(ctx, "邮箱地址无效", Toast.LENGTH_LONG).show();
            return true;
        }
        String subject = uri.getQueryParameter("subject");
        String body = uri.getQueryParameter("body");
        String domain = addr.substring(addr.lastIndexOf('@') + 1).toLowerCase(Locale.ROOT);
        PackageManager pm = ctx.getPackageManager();

        // 1) mail app matching the recipient domain, if installed
        for (String pkg : candidates(domain)) {
            try {
                pm.getPackageInfo(pkg, 0);
            } catch (Exception e) {
                continue;
            }
            try {
                Intent i = compose(addr, subject, body);
                i.setPackage(pkg);
                ctx.startActivity(i);
                return true;
            } catch (Exception e) {
                // fall through to chooser
            }
        }

        // 2) system chooser, QQ/TIM chat components excluded
        Intent base = compose(addr, subject, body);
        List<ResolveInfo> list = pm.queryIntentActivities(base, PackageManager.MATCH_ALL);
        ArrayList<ComponentName> exclude = new ArrayList<ComponentName>();
        boolean anyMail = false;
        if (list != null) {
            for (ResolveInfo r : list) {
                if (r.activityInfo == null) continue;
                String pkg = r.activityInfo.packageName;
                if (isChat(pkg)) {
                    exclude.add(new ComponentName(pkg, r.activityInfo.name));
                } else {
                    anyMail = true;
                }
            }
        }
        if (!anyMail) {
            Toast.makeText(ctx, "没有找到邮箱应用，请先安装邮箱应用", Toast.LENGTH_LONG).show();
            return true;
        }
        try {
            Intent chooser = Intent.createChooser(base, "选择邮箱应用");
            if (!exclude.isEmpty()) {
                chooser.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,
                        (android.os.Parcelable[]) exclude.toArray(new ComponentName[exclude.size()]));
            }
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(chooser);
        } catch (Exception e) {
            Toast.makeText(ctx, "没有找到邮箱应用，请先安装邮箱应用", Toast.LENGTH_LONG).show();
        }
        return true;
    }
}
