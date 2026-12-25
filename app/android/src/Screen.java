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
    static final int WHITE = Color.WHITE, CLEAR = Color.TRANSPARENT;
    int INK, GREY, BG, BLUE, KEY, LIGHT, LINE, GREEN, RED, BAR;
    boolean dark;
    void palette() {
        dark = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
            == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        INK = dark ? WHITE : Color.BLACK;
        GREY = dark ? 0xffa4a4ab : 0xff76767c;
        BG = dark ? Color.BLACK : WHITE;
        BLUE = dark ? 0xff0a84ff : 0xff007aff;
        KEY = dark ? 0xff333335 : 0xffededf0;
        LIGHT = dark ? 0xff29292c : 0xfff2f2f7;
        LINE = dark ? 0xff37373c : 0xffd9d9de;
        GREEN = dark ? 0xff30d158 : 0xff34c759;
        RED = dark ? 0xffff453a : 0xffff3b30;
        BAR = dark ? 0xfa1e1e20 : 0xfaffffff;
    }
    void backdrop(boolean calling) {
        if (calling) {
            root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff39465c,0xff212738,0xff14171e}));
        } else root.setBackgroundColor(BG);
        boolean light = !calling && !dark;
        Window w = getWindow();
        w.setStatusBarColor(calling ? 0xff39465c : BG);
        w.setNavigationBarColor(calling ? 0xff14171e : BG);
        if (Build.VERSION.SDK_INT >= 30) {
            int mask=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (w.getInsetsController()!=null) w.getInsetsController().setSystemBarsAppearance(light?mask:0,mask);
        } else {
            root.setSystemUiVisibility(light ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
        }
    }
    static final int FULL = -1, WRAP = -2;
    LinearLayout root;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        root = column();
        palette();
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
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(dark?0x30ffffff:0x21000000),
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
    TextView bold(TextView v) { v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL)); return v; }
    TextView button(String text,int color,int bg,Runnable run) {
        TextView b = bold(label(text,16,color));
        click(b,bg,28,run);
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
    private AlertDialog confirmation;
    void dismissConfirmation() {
        if (confirmation!=null) confirmation.dismiss();
        confirmation=null;
    }
    void confirm(String title,String text,String action,Runnable run) {
        dismissConfirmation();
        confirmation=new AlertDialog.Builder(this,dark?android.R.style.Theme_Material_Dialog_Alert:android.R.style.Theme_Material_Light_Dialog_Alert).setTitle(title).setMessage(text).setNegativeButton("取消",null)
            .setPositiveButton(action,(d,w)->run.run()).show();
    }
    void hideIM() {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(root.getWindowToken(),0);
    }
}
