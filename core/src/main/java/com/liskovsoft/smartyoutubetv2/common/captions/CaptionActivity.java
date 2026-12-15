package com.liskovsoft.smartyoutubetv2.common.captions;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.util.ArrayDeque;
import static com.liskovsoft.smartyoutubetv2.common.captions.CaptionSettings.label;

public final class CaptionActivity extends Activity {
    private final ArrayDeque<View> pages = new ArrayDeque<>();
    private final ArrayDeque<View> focus = new ArrayDeque<>();
    private boolean first;

    static boolean open(Context context, boolean first) {
        Intent intent = new Intent(context, CaptionActivity.class).putExtra("first", first);
        if (context.getPackageManager().resolveActivity(intent, 0) == null) return false;
        if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
        return true;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN |
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        first = getIntent().getBooleanExtra("first", false);
        CaptionSettings.show(this, first);
    }

    private int dp(int size) {
        return Math.round(size * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable surface(int color, int border) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(2));
        shape.setColor(color);
        shape.setStroke(dp(2), border);
        return shape;
    }

    private void decorate(View item) {
        if (item instanceof CaptionStyle.Box) return;
        if (item instanceof Spinner || item instanceof Button || item instanceof EditText || item instanceof SeekBar) {
            StateListDrawable states = new StateListDrawable();
            states.addState(new int[]{android.R.attr.state_focused}, surface(0xff454545, 0));
            states.addState(new int[]{android.R.attr.state_pressed}, surface(0xff565656, 0));
            states.addState(new int[]{}, surface(0x00000000, 0));
            if (!(item instanceof SeekBar)) item.setBackground(states);
            item.setMinimumHeight(dp(48));
            item.setPadding(dp(16), dp(6), dp(16), dp(6));
            if (item instanceof TextView) {
                TextView text=(TextView)item;
                text.setAllCaps(false);
                text.setTextSize(17);
                text.setTextColor(0xfff5f5f5);
                if (item instanceof Button && !(item instanceof CheckBox)) text.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
            }
            item.setFocusable(true);
            item.setFocusableInTouchMode(true);
            if (item instanceof EditText) {
                EditText field = (EditText)item;
                field.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
                field.setOnClickListener(view -> ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE))
                        .showSoftInput(field, InputMethodManager.SHOW_IMPLICIT));
            }
        } else if (item instanceof TextView) {
            TextView text=(TextView)item;
            text.setTextSize(14);
            text.setTextColor(0xffbdbdbd);
            text.setPadding(dp(16),dp(12),dp(16),dp(4));
        } else if (item instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)item;
            if (group instanceof ScrollView) group.setFocusable(false);
            for (int index = 0; index < group.getChildCount(); index++) {
                View child = group.getChildAt(index);
                decorate(child);
                if (group instanceof LinearLayout && child.getLayoutParams() instanceof LinearLayout.LayoutParams
                        && (child instanceof Button || child instanceof Spinner || child instanceof EditText || child instanceof SeekBar)) {
                    ((LinearLayout.LayoutParams)child.getLayoutParams()).bottomMargin = dp(1);
                }
            }
        }
    }

    private Button action(String text, Runnable click) {
        Button button = new Button(this);
        button.setText(text);
        button.setOnClickListener(view -> click.run());
        decorate(button);
        button.setGravity(Gravity.CENTER);
        return button;
    }

    Runnable page(String title, View content, CaptionEditors.Save save) {
        if (!pages.isEmpty()) focus.push(getCurrentFocus() == null ? pages.peek() : getCurrentFocus());
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xff181818);
        int inset = Math.max(dp(24),(getResources().getDisplayMetrics().widthPixels-dp(660))/2);
        root.setPadding(inset, dp(15), inset, dp(14));
        TextView heading = new TextView(this);
        heading.setText(title);
        heading.setTextColor(0xffffffff);
        heading.setTextSize(25);
        heading.setPadding(dp(16), dp(8), 0, dp(12));
        root.addView(heading);
        decorate(content);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.END);
        bar.setPadding(0, dp(8), 0, 0);
        Runnable close = () -> { if (pages.peek() == root) onBackPressed(); };
        bar.addView(action(first && pages.isEmpty() ? label("Skip", "跳过") : getString(android.R.string.cancel), close));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(130), -2);
        params.leftMargin = dp(12);
        Button confirm = action(label("Save", "保存"), () -> { if (save.apply()) close.run(); });
        bar.addView(confirm, params);
        root.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        pages.push(root);
        setContentView(root);
        content.post(() -> {
            if (pages.peek() != root) return;
            java.util.ArrayList<View> items = content.getFocusables(View.FOCUS_FORWARD);
            if (!items.isEmpty()) items.get(0).requestFocus();
        });
        return close;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        View selected = getCurrentFocus();
        int key = event.getKeyCode();
        if (selected instanceof EditText && (key == KeyEvent.KEYCODE_DPAD_UP || key == KeyEvent.KEYCODE_DPAD_DOWN)
                && ((EditText)selected).getLineCount() <= 1) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                View next = selected.focusSearch(key == KeyEvent.KEYCODE_DPAD_UP ? View.FOCUS_UP : View.FOCUS_DOWN);
                if (next != null) next.requestFocus();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override public void onBackPressed() {
        if (pages.size() > 1) {
            pages.pop();
            setContentView(pages.peek());
            focus.pop().requestFocus();
        } else {
            if (first) CaptionSettings.prefs.edit().putBoolean("introduced", true).apply();
            finish();
        }
    }
}
