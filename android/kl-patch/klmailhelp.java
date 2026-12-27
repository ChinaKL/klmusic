import android.content.Context;
import android.content.Intent;

/** Register-page email tutorial (3.0.33).
* Opened from the small round "!" button beside the email
* field on the register form. Tutorial text lives here so
* the hand-written COUI dialog lambda stays a thin shell.
* Allowed domains mirror the server allowlist exactly:
* disposable/temporary mailboxes are rejected server-side. */
public final class klmailhelp {
private klmailhelp() {}

public static void open(Context ctx) {
try {
Intent i = new Intent();
i.setClassName(ctx, "com.klmusic.app.klmailhelppage");
i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
ctx.startActivity(i);
} catch (Throwable ignored) {}
}

public static final String TITLE = "新手教程：邮箱注册";

public static final String BODY =
"注册需要一个常用邮箱，用来接收 6 位验证码和找回密码。"
+ "临时邮箱、一次性邮箱不能用，只支持下面这些大邮箱。\n\n"
+ "\n"
+ "你的 QQ 号后面加 @qq.com 就是邮箱，例如 QQ 号 12345678，"
+ "邮箱就是 12345678@qq.com。\n"
+ "先确认邮箱能用：打开 QQ，在顶部搜索框搜「QQ邮箱」进入，"
+ "或用浏览器打开 mail.qq.com，用 QQ 账号登录开通。"
+ "能正常看到收件箱，就可以回来注册了。\n\n"
+ "\n"
+ "163 邮箱 @163.com、126 邮箱 @126.com、Yeah 邮箱 @yeah.net："
+ "打开 mail.163.com 注册或登录，也可以用「网易邮箱大师」App 登录查看。\n\n"
+ "\n"
+ "· Foxmail @foxmail.com：在 QQ 邮箱设置里开通的别名邮箱。\n"
+ "· Gmail @gmail.com / @googlemail.com：谷歌账号邮箱，用 Gmail App 查看。\n"
+ "· Outlook @outlook.com、Hotmail @hotmail.com、Live @live.com、"
+ "MSN @msn.com：微软账号邮箱，打开 outlook.live.com 登录。\n"
+ "· iCloud @icloud.com / @me.com：苹果账号的 iCloud 邮件，"
+ "在 iPhone 设置里开通 iCloud 邮件后使用。\n"
+ "· Yahoo @yahoo.com、Proton @proton.me / @protonmail.com。\n"
+ "· 新浪 @sina.com / @sina.cn、搜狐 @sohu.com、阿里云 @aliyun.com、"
+ "21CN @21cn.com。\n"
+ "· 手机邮箱：移动手机号 @139.com、电信手机号 @189.cn、"
+ "联通手机号 @wo.cn，一般随手机号开通，在对应邮箱 App 或网页登录。\n\n"
+ "\n"
+ "1. 在注册页填好账号名、密码和上面的邮箱；\n"
+ "2. 点「获取验证码」，去邮箱收件箱找 6 位数字验证码；\n"
+ "3. 验证码 10 分钟内有效，填回注册页，点注册即可。\n\n"
+ "\n"
+ "先检查邮箱有没有填错，再看垃圾箱、广告邮件、订阅邮件文件夹；"
+ "QQ 邮箱还要确认已开通并能登录。等一两分钟还没到，再重新获取一次，"
+ "不要连续猛点。\n\n"
+ "没有邮箱的话，先按上面开通一个 QQ 邮箱或 163 邮箱，"
+ "最简单，也方便以后找回密码。";
}
