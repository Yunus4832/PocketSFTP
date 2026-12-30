package dev.yunus.pocket;

import android.app.Activity;
import android.content.*;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.view.*;
import android.widget.*;

public class Main extends Activity {
  private int background = 0xfff3f7f5, surface = Color.WHITE, secondary = 0xffedf5f1,
              action = 0xff006951, green = 0xff006951, ink = 0xff152e29, muted = 0xff506861,
              mint = 0xffd5f6e8;
  private Uri tree;
  private LinearLayout body;
  private boolean starting, manage;
  private final Devices devices = new Devices(this);
  private final BroadcastReceiver updates = new BroadcastReceiver() {
    @Override
    public void onReceive(Context c, Intent i) {
      starting = false;
      render();
    }
  };

  private int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  private GradientDrawable fill(int color, int radius) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(color);
    d.setCornerRadius(dp(radius));
    return d;
  }

  private <T extends View> T add(LinearLayout parent, T v, int gap) {
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
    p.topMargin = dp(gap);
    parent.addView(v, p);
    return v;
  }

  private TextView label(LinearLayout p, String s, int size, int color, int gap) {
    TextView t = add(p, new TextView(this), gap);
    t.setText(s);
    t.setTextColor(color);
    t.setTextSize(size);
    if (size >= 20)
      t.setTypeface(Typeface.DEFAULT_BOLD);
    return t;
  }

  private Button secondaryButton(LinearLayout parent, String s, View.OnClickListener listener) {
    return button(parent, s, green, secondary, true, listener);
  }

  private Button primaryButton(
      LinearLayout parent, String s, int bg, View.OnClickListener listener) {
    return button(parent, s, Color.WHITE, bg, false, listener);
  }

  private Button button(LinearLayout parent, String s, int color, int bg, boolean outlined,
      View.OnClickListener action) {
    Button b = add(parent, new Button(this), 16);
    b.setAllCaps(false);
    b.setText(s);
    b.setTextSize(17);
    b.setTextColor(color);
    // Keep the custom pill flat even when the platform animates pressed buttons.
    b.setStateListAnimator(null);
    b.setElevation(0);
    b.setTranslationZ(0);
    ColorStateList ripple = ColorStateList.valueOf((color & 0x00ffffff) | 0x30000000);
    GradientDrawable shape = fill(bg, 28);
    if (outlined && !isDark()) {
      shape.setColor(0xffdcefe7);
      shape.setStroke(dp(1), 0xff568777);
    }
    b.setBackground(new RippleDrawable(ripple, shape, fill(Color.WHITE, 28)));
    b.setMinHeight(dp(54));
    b.setOnClickListener(action);
    return b;
  }

  private LinearLayout card(int color) {
    LinearLayout p = add(body, new LinearLayout(this), 18);
    p.setOrientation(LinearLayout.VERTICAL);
    p.setPadding(dp(20), dp(18), dp(20), dp(18));
    p.setBackground(fill(color, 24));
    return p;
  }

  private boolean isDark() {
    return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
        == Configuration.UI_MODE_NIGHT_YES;
  }

  private void permissionSwitch(LinearLayout parent) {
    Switch edit = add(parent, new Switch(this), 14);
    edit.setText("允许修改和删除");
    edit.setTextColor(ink);
    edit.setTextSize(16);
    edit.setTypeface(Typeface.DEFAULT_BOLD);
    edit.setBackground(fill(secondary, 16));
    edit.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
    edit.setPadding(dp(14), dp(8), dp(14), dp(8));
    edit.setMinHeight(dp(56));
    edit.setSwitchPadding(dp(8));
    edit.setShowText(false);
    edit.setSplitTrack(false);

    // Switch shrinks the track to match the thumb's optical insets. Use a matching
    // stroke instead, so both ends share the same radius and center in either state.
    boolean dark = isDark();
    int diameter = dp(26);
    ColorStateList trackColors =
        new ColorStateList(new int[][] {new int[] {android.R.attr.state_checked}, new int[0]},
            new int[] {green, dark ? 0xff9eb2aa : 0xff667c75});
    GradientDrawable track = new GradientDrawable();
    track.setColor(trackColors);
    track.setSize(2 * diameter, diameter);
    track.setCornerRadius(diameter / 2f);

    GradientDrawable thumb = new GradientDrawable();
    thumb.setShape(GradientDrawable.OVAL);
    thumb.setSize(diameter, diameter);
    thumb.setColor(dark ? 0xff102923 : Color.WHITE);
    thumb.setStroke(dp(1), trackColors);

    edit.setSwitchMinWidth(2 * diameter);
    edit.setTrackTintList(null);
    edit.setThumbTintList(null);
    edit.setTrackDrawable(track);
    edit.setThumbDrawable(thumb);
    edit.setChecked(manage);

    TextView hint = label(parent, permissionHint(manage), 14, muted, 8);
    edit.setOnCheckedChangeListener((v, checked) -> {
      manage = checked;
      hint.setText(permissionHint(checked));
    });
  }

  private String permissionHint(boolean enabled) {
    return enabled ? "已开启 · 本次可重命名、覆盖和永久删除文件" : "已关闭 · 只能下载和新增文件";
  }

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);

    ScrollView scroll = new ScrollView(this);
    boolean dark = isDark();
    if (dark) {
      background = 0xff101916;
      surface = 0xff1b2824;
      secondary = 0xff2b4039;
      ink = 0xffe5f4ef;
      muted = 0xffb5cac1;
      mint = 0xff16382f;
      green = 0xff83e0bd;
    }

    scroll.setBackgroundColor(background);
    if (!dark)
      getWindow().getDecorView().setSystemUiVisibility(
          View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);

    body = new LinearLayout(this);
    body.setOrientation(LinearLayout.VERTICAL);
    scroll.setOnApplyWindowInsetsListener((v, i) -> {
      body.setPadding(dp(22), i.getSystemWindowInsetTop() + dp(22), dp(22),
          i.getSystemWindowInsetBottom() + dp(24));
      return i;
    });
    scroll.addView(body);
    setContentView(scroll);

    String saved = getPreferences(0).getString("tree", null);
    if (saved != null)
      tree = Uri.parse(saved);
  }

  @Override
  protected void onStart() {
    super.onStart();
    IntentFilter f = new IntentFilter(Share.UPDATE);
    if (Build.VERSION.SDK_INT >= 33)
      registerReceiver(updates, f, RECEIVER_NOT_EXPORTED);
    else
      registerReceiver(updates, f);
    starting = false;
    render();
  }

  @Override
  protected void onStop() {
    devices.close();
    unregisterReceiver(updates);
    super.onStop();
  }

  private void pick() {
    startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                               .addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | 3),
        1);
  }

  @Override
  protected void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (result != RESULT_OK || data == null || data.getData() == null)
      return;

    Uri next = data.getData();
    try {
      getContentResolver().takePersistableUriPermission(next, 3);
      Uri prev = tree;
      tree = next;
      manage = false;
      getPreferences(0).edit().putString("tree", next.toString()).apply();
      Share.error = "";

      if (prev != null && !prev.equals(next))
        try {
          getContentResolver().releasePersistableUriPermission(prev, 3);
        } catch (SecurityException ignored) {
        }
    } catch (SecurityException e) {
      Share.error = "请选一个允许读写的本地文件夹";
    }
    render();
  }

  private void start() {
    if (Build.VERSION.SDK_INT >= 33
        && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0
        && !getPreferences(0).getBoolean("asked", false)) {
      getPreferences(0).edit().putBoolean("asked", true).apply();
      requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 2);
      return;
    }
    starting = true;
    render();
    startForegroundService(new Intent(this, Share.class).setData(tree).putExtra("manage", manage));
    manage = false;
  }

  @Override
  public void onRequestPermissionsResult(int code, String[] names, int[] results) {
    super.onRequestPermissionsResult(code, names, results);
    if (code == 2)
      start();
  }

  private void render() {
    devices.refresh();
    body.removeAllViews();
    boolean busy = Share.state.active || starting, ready = !Share.state.password.isEmpty();

    label(body, "口袋 SFTP", 28, ink, 0);
    label(body, "在同一 Wi-Fi 下与电脑传输文件", 15, muted, 6);
    LinearLayout box = card(mint);
    label(box, ready ? "●  共享中" : busy ? "正在启动…" : "○  未共享", 16, green, 0);

    if (ready) {
      String url = "sftp://phone@" + Share.state.address + ":8022";
      label(box, url, 18, ink, 16).setTextIsSelectable(true);
      label(box, "已配对的电脑可直接连接。首次使用密钥连接时，请在手机上确认。", 15, muted, 10);
      secondaryButton(box, "查看临时密码", v -> {
        String code = Share.state.password;
        if (code.isEmpty())
          return;

        android.text.SpannableString message = new android.text.SpannableString(
            code + "\n\n用户名  phone\n连续输错 5 次，密码登录暂停 60 秒。");
        message.setSpan(new android.text.style.RelativeSizeSpan(1.8f), 0, code.length(),
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        message.setSpan(new android.text.style.TypefaceSpan("monospace"), 0, code.length(),
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

        android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(this)
                                          .setTitle("临时密码 · 本次共享有效")
                                          .setMessage(message)
                                          .setPositiveButton("关闭", null)
                                          .create();
        dlg.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dlg.show();
      });
    } else {
      label(box, tree == null ? "选择要共享的文件夹" : "准备好后开启共享", 21, ink, 14);
      label(box, tree == null ? "仅共享你选择的文件夹。" : "下方的权限设置仅对本次共享生效。", 15,
          muted, 8);
    }

    if (tree != null) {
      LinearLayout dir = card(surface);
      label(dir, "共享文件夹", 14, muted, 0);
      label(dir, DocumentsContract.getTreeDocumentId(tree).replace("primary:", ""), 17, ink, 6);
      if (busy) {
        label(dir,
            (Share.state.active ? Share.state.manage : manage) ? "可修改、重命名和永久删除"
                                                               : "仅下载和新增文件",
            14, muted, 10);
      } else {
        permissionSwitch(dir);
      }
      if (!busy)
        secondaryButton(dir, "更换文件夹", v -> pick());
    }

    if (!busy && !Share.error.isEmpty())
      label(body, Share.error, 16, 0xffa83024, 14);
    if (!busy)
      primaryButton(body, tree == null ? "选择文件夹" : "开启共享", action, v -> {
        if (tree == null)
          pick();
        else
          start();
      });
    else
      primaryButton(body, "停止共享", 0xffab392e, v -> stopService(new Intent(this, Share.class)));
    secondaryButton(body, "已配对设备", v -> devices.manage());

    if (ready) {
      label(body, "电脑终端连接命令", 14, muted, 20);
      label(body, "sftp -P 8022 phone@" + Share.state.address, 15, ink, 5)
          .setTextIsSelectable(true);
      label(body, "主机指纹  ·  ED25519", 14, muted, 14);
      label(body, Share.state.fingerprint, 13, muted, 4).setTextIsSelectable(true);
    }
  }
}
