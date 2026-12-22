package ir.tamir.dialer;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.CallLog;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.telephony.TelephonyManager;
import android.text.InputType;
import android.view.View;
import android.widget.*;
import org.json.*;
import java.text.SimpleDateFormat;
import java.util.*;

public class MainActivity extends Activity {
  static final int MAX_TRY = 5;
  final Handler h = new Handler(Looper.getMainLooper());
  final ArrayList<Integer> queue = new ArrayList<>();
  final HashSet<Integer> postponed = new HashSet<>();
  JSONArray list = new JSONArray();
  LinearLayout rows;
  boolean waiting;
  long started;
  int tries, checks;
  AlertDialog dialog;

  public void onCreate(Bundle b) {
    super.onCreate(b);
    try { list = new JSONArray(prefs().getString("list", "[]")); } catch (JSONException e) {}
    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
    root.setPadding(32, 32, 32, 32);
    button(root, "▶ شروع تماس", v -> start());
    button(root, "■ توقف", v -> stop());
    button(root, "+ افزودن دستی", v -> addDialog("", ""));
    button(root, "+ از مخاطبین گوشی", v ->
      startActivityForResult(new Intent(Intent.ACTION_PICK, Phone.CONTENT_URI), 1));
    rows = new LinearLayout(this);
    rows.setOrientation(LinearLayout.VERTICAL);
    ScrollView s = new ScrollView(this);
    s.addView(rows);
    root.addView(s);
    setContentView(root);
    draw();
  }

  SharedPreferences prefs() { return getSharedPreferences("data", MODE_PRIVATE); }
  void save() { prefs().edit().putString("list", list.toString()).apply(); draw(); }
  void toast(String t) { Toast.makeText(this, t, Toast.LENGTH_LONG).show(); }
  void button(LinearLayout p, String t, View.OnClickListener l) {
    Button x = new Button(this); x.setText(t); x.setOnClickListener(l); p.addView(x);
  }

  void draw() {
    rows.removeAllViews();
    for (int i = 0; i < list.length(); i++) {
      final int n = i;
      JSONObject c = list.optJSONObject(i);
      TextView t = new TextView(this);
      t.setText(c.optString("name") + "  |  " + c.optString("phone") + "\n" + c.optString("notes"));
      t.setTextSize(16);
      t.setPadding(8, 24, 8, 24);
      t.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle(c.optString("name"))
        .setMessage(c.optString("notes"))
        .setPositiveButton("یادداشت جدید", (d, w) -> noteDialog(n, false))
        .setNegativeButton("حذف", (d, w) -> { stop(); list.remove(n); save(); })
        .setNeutralButton("بستن", null).show());
      rows.addView(t);
    }
  }

  EditText field(String hint, String value, int type) {
    EditText e = new EditText(this);
    e.setHint(hint); e.setText(value); e.setInputType(type);
    return e;
  }

  void addDialog(String name, String phone) {
    LinearLayout box = new LinearLayout(this);
    box.setOrientation(LinearLayout.VERTICAL);
    EditText a = field("نام فروشگاه", name, InputType.TYPE_CLASS_TEXT);
    EditText p = field("شماره", phone, InputType.TYPE_CLASS_PHONE);
    box.addView(a); box.addView(p);
    new AlertDialog.Builder(this).setTitle("مخاطب جدید").setView(box)
      .setPositiveButton("ذخیره", (d, w) -> {
        if (p.getText().toString().trim().isEmpty()) return;
        try {
          list.put(new JSONObject().put("name", a.getText().toString())
            .put("phone", p.getText().toString().trim()).put("notes", ""));
        } catch (JSONException e) {}
        save();
      }).setNegativeButton("لغو", null).show();
  }

  protected void onActivityResult(int req, int res, Intent data) {
    if (req != 1 || res != RESULT_OK || data == null) return;
    try (Cursor c = getContentResolver().query(data.getData(),
        new String[]{Phone.DISPLAY_NAME, Phone.NUMBER}, null, null, null)) {
      if (c != null && c.moveToFirst()) addDialog(c.getString(0), c.getString(1));
    }
  }

  boolean allowed() {
    String[] p = {Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE,
      Manifest.permission.READ_CALL_LOG};
    for (String x : p)
      if (checkSelfPermission(x) != PackageManager.PERMISSION_GRANTED) {
        requestPermissions(p, 2);
        toast("اجازه‌ها را تأیید کنید و دوباره «شروع» را بزنید");
        return false;
      }
    return true;
  }

  void start() {
    if (!allowed() || list.length() == 0) return;
    stop();
    for (int i = 0; i < list.length(); i++) queue.add(i);
    tries = 0;
    call();
  }

  void stop() {
    h.removeCallbacksAndMessages(null);
    waiting = false;
    queue.clear();
    postponed.clear();
  }

  void call() {
    if (queue.isEmpty()) { toast("لیست تمام شد"); return; }
    String phone = list.optJSONObject(queue.get(0)).optString("phone");
    tries++;
    checks = 0;
    waiting = true;
    started = System.currentTimeMillis();
    try {
      startActivity(new Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(phone))));
    } catch (Exception e) { stop(); toast("تماس برقرار نشد"); }
  }

  protected void onResume() {
    super.onResume();
    if (waiting) h.postDelayed(this::check, 2000);
  }

  protected void onPause() {
    super.onPause();
    h.removeCallbacksAndMessages(null);
  }

  void check() {
    if (!waiting) return;
    TelephonyManager tm = (TelephonyManager) getSystemService(TELEPHONY_SERVICE);
    long duration = -1;
    if (tm.getCallState() == TelephonyManager.CALL_STATE_IDLE) {
      try (Cursor c = getContentResolver().query(CallLog.Calls.CONTENT_URI,
          new String[]{CallLog.Calls.DURATION},
          CallLog.Calls.TYPE + "=" + CallLog.Calls.OUTGOING_TYPE + " AND " + CallLog.Calls.DATE + ">=?",
          new String[]{String.valueOf(started - 2000)}, CallLog.Calls.DATE + " DESC")) {
        if (c != null && c.moveToFirst()) duration = c.getLong(0);
      }
      if (duration < 0 && ++checks >= 5) {
        stop(); toast("نتیجه تماس پیدا نشد؛ متوقف شد"); return;
      }
    }
    if (duration < 0) { h.postDelayed(this::check, 2000); return; }
    waiting = false;
    if (duration > 0) noteDialog(queue.get(0), true);
    else retry();
  }

  void retry() {
    if (tries >= MAX_TRY) {
      int n = queue.remove(0);
      if (postponed.add(n)) queue.add(n);  // یک بار دیگر در آخر لیست
      tries = 0;
    }
    countdown("وصل نشد، تماس بعدی...");
  }

  void countdown(String title) {
    if (queue.isEmpty()) { toast("لیست تمام شد"); return; }
    dialog = new AlertDialog.Builder(this).setTitle(title)
      .setMessage(list.optJSONObject(queue.get(0)).optString("name"))
      .setCancelable(false)
      .setNegativeButton("توقف", (d, w) -> stop()).show();
    h.postDelayed(new Runnable() {
      public void run() { dialog.dismiss(); call(); }
    }, 3000);
  }

  void noteDialog(int n, boolean auto) {
    JSONObject c = list.optJSONObject(n);
    EditText e = field("قیمت قطعه، موجودی و ...", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
    AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(c.optString("name")).setView(e)
      .setCancelable(false)
      .setPositiveButton(auto ? "ذخیره و بعدی" : "ذخیره", (d, w) -> {
        String note = e.getText().toString().trim();
        if (!note.isEmpty()) {
          String date = new SimpleDateFormat("MM/dd HH:mm", Locale.US).format(new Date());
          try { c.put("notes", date + " — " + note + "\n" + c.optString("notes")); } catch (JSONException x) {}
          save();
        }
        if (auto) { queue.remove(0); tries = 0; countdown("تماس بعدی..."); }
      });
    if (auto) {
      b.setNeutralButton("وصل نشد، دوباره", (d, w) -> retry());
      b.setNegativeButton("توقف", (d, w) -> stop());
    } else b.setNegativeButton("لغو", null);
    b.show();
  }
}
