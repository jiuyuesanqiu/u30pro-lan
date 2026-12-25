package org.u30lan.client;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.content.res.ColorStateList;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;

abstract class Screen extends Activity {
    static final int INK = 0xff142828, GREY = 0xff5c6c71, TEAL = 0xff007c71,
        WHITE = Color.WHITE, LIGHT = 0xfff1f5f6, MINT = 0xffdef5ef, RED = 0xffc83240;
    static final int FULL = -1, WRAP = -2;
    LinearLayout root;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        root = column();
        root.setBackgroundColor(WHITE);
        root.setOnApplyWindowInsetsListener((v,insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets edge = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                int pad = Math.max(0, (getResources().getDisplayMetrics().widthPixels-dp(540))/2);
                root.setPadding(pad+edge.left, edge.top, pad+edge.right, edge.bottom);
            }
            return insets;
        });
        if (Build.VERSION.SDK_INT>=30) getWindow().setDecorFitsSystemWindows(false);
        setContentView(root);
    }
    int dp(float n) { return Math.round(n*getResources().getDisplayMetrics().density); }
    LinearLayout column() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        return box;
    }
    LinearLayout row() {
        LinearLayout box = new LinearLayout(this);
        box.setGravity(Gravity.CENTER);
        return box;
    }
    void pad(View v, int h, int y) { v.setPadding(dp(h),dp(y),dp(h),dp(y)); }
    LinearLayout.LayoutParams fit(int w,int h) {
        return new LinearLayout.LayoutParams(w>0?dp(w):w,h>0?dp(h):h);
    }
    void flex(LinearLayout parent, View child) {
        boolean v = parent.getOrientation()==LinearLayout.VERTICAL;
        parent.addView(child,new LinearLayout.LayoutParams(v?FULL:0,v?0:WRAP,1));
    }
    void space(LinearLayout parent,int height) { parent.addView(new Space(this),fit(height,height)); }
    LinearLayout scroll(LinearLayout parent, int padding) {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        LinearLayout col = column();
        pad(col,padding,0);
        sv.addView(col);
        flex(parent,sv);
        return col;
    }
    GradientDrawable shape(int color,int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }
    void click(View v,int color,int radius,Runnable run) {
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2500524A),
            shape(color,radius),shape(WHITE,radius)));
        v.setOnClickListener(t -> run.run());
        v.setFocusable(true);
    }
    TextView label(String s,int size,int color) {
        TextView v = new TextView(this);
        v.setText(s); v.setTextSize(size); v.setTextColor(color);
        v.setGravity(Gravity.CENTER);
        return v;
    }
    TextView left(String text,int size,int color) {
        TextView v=label(text,size,color);
        v.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
        return v;
    }
    TextView bold(TextView v) { v.setTypeface(Typeface.DEFAULT_BOLD); return v; }
    TextView button(String text,int color,int bg,Runnable run) {
        TextView b = bold(label(text,16,color));
        click(b,bg,16,run);
        pad(b,14,12);
        b.setMinHeight(dp(50));
        return b;
    }
    EditText input(String hint,String value,int type) {
        EditText e = new EditText(this);
        e.setHint(hint); e.setHintTextColor(GREY); e.setTextColor(INK);
        e.setInputType(type);
        e.setTextSize(17);
        e.setText(value);
        e.setBackground(shape(LIGHT,16));
        pad(e,16,14);
        e.setMinHeight(dp(52));
        e.setSaveEnabled(false);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        e.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        return e;
    }
    View actionIcon(String name,String description,int color,int bg,int size,Runnable run) {
        LinearLayout v = row();
        v.setContentDescription(description);
        v.addView(new Symbol(this,name,color),fit(size/2-2,size/2-2));
        click(v,bg,size/2,run);
        return v;
    }
    void toast(String text) { Toast.makeText(this,text,Toast.LENGTH_LONG).show(); }
    void confirm(String title,String text,String action,Runnable run) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(text).setNegativeButton("取消",null)
            .setPositiveButton(action,(d,w)->run.run()).show();
    }
    void hideIM() {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(root.getWindowToken(),0);
    }
}
