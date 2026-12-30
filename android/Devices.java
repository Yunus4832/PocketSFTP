package dev.yunus.pocket;

import android.app.*;
import android.content.*;
import android.view.*;
import android.widget.*;

final class Devices {
  private final Activity owner;
  private AlertDialog prompt;
  private Pairing.Request shown;

  Devices(Activity owner) {
    this.owner = owner;
  }

  void close() {
    if (prompt != null)
      prompt.dismiss();
    prompt = null;
    shown = null;
  }

  void refresh() {
    Pairing pairing = Share.state.pairing;
    Pairing.Request r = pairing == null ? null : pairing.current();
    if (shown == r)
      return;
    close();
    if (r == null)
      return;

    shown = r;
    EditText name = new EditText(owner);
    name.setHint("设备名称（选填）");
    name.setSingleLine();
    name.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(36)});
    int inset = (int) (24 * owner.getResources().getDisplayMetrics().density);
    FrameLayout frame = new FrameLayout(owner);
    frame.setPadding(inset, 0, inset, 0);
    frame.addView(name);

    prompt = new AlertDialog.Builder(owner)
                 .setTitle("允许这台电脑连接？")
                 .setMessage("来源  " + r.peer + "\n\n电脑公钥指纹\n" + r.fingerprint
                     + "\n\n请核对指纹。配对后，这台电脑可免密访问当前共享文件夹。")
                 .setView(frame)
                 .setNegativeButton("拒绝", (d, w) -> pairing.decide(r, false))
                 .setNeutralButton("仅本次", (d, w) -> pairing.decide(r, true))
                 .setPositiveButton("配对",
                     (d, w) -> {
                       pairing.remember(r, name.getText().toString().trim(),
                           () -> report("请求已过期或保存失败，请重试"));
                     })
                 .setOnCancelListener(d -> pairing.decide(r, false))
                 .create();

    prompt.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    prompt.show();
    prompt.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
    prompt.getButton(AlertDialog.BUTTON_NEUTRAL).setFilterTouchesWhenObscured(true);
  }

  private void report(String message) {
    owner.runOnUiThread(
        () -> Toast.makeText(owner.getApplicationContext(), message, Toast.LENGTH_LONG).show());
  }

  void manage() {
    SharedPreferences prefs = owner.getSharedPreferences("trusted", 0);
    String[] keys = prefs.getAll().keySet().toArray(new String[0]);
    String[] labels = new String[keys.length];
    for (int i = 0; i < keys.length; i++) {
      String k = keys[i];
      int split = k.lastIndexOf('|');
      String folder = android.provider.DocumentsContract.getTreeDocumentId(
          android.net.Uri.parse(k.substring(0, split)));
      labels[i] = prefs.getString(k, "") + "  ·  " + folder.replace("primary:", "") + "\n"
          + k.substring(split + 1);
    }

    AlertDialog.Builder builder =
        new AlertDialog.Builder(owner).setTitle("已配对设备").setNegativeButton("关闭", null);
    if (keys.length == 0)
      builder.setMessage(
          "还没有配对设备。开启共享后，在电脑上使用 SSH 密钥连接，让口袋 SFTP 保持在前台。");
    else
      builder.setItems(labels,
          (d, i)
              -> new AlertDialog.Builder(owner)
                  .setTitle("撤销配对？")
                  .setMessage(labels[i] + "\n\n撤销会停止当前共享并断开所有连接。")
                  .setNegativeButton("取消", null)
                  .setPositiveButton("撤销",
                      (dialog, w) -> {
                        owner.stopService(new Intent(owner, Share.class));
                        Pairing.revoke(prefs, keys[i], () -> report("撤销失败，请重试"));
                      })
                  .show());

    builder.show();
  }
}
