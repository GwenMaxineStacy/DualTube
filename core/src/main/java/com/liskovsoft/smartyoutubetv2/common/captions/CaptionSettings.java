package com.liskovsoft.smartyoutubetv2.common.captions;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.liskovsoft.sharedutils.okhttp.CaptionNetwork;
import java.util.Locale;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import android.widget.Button;
import okhttp3.HttpUrl;

public final class CaptionSettings {
    static SharedPreferences prefs;
    static boolean debug;

    public static void initialize(Context context) {
        com.liskovsoft.sharedutils.prefs.GlobalPreferences global =
                com.liskovsoft.sharedutils.prefs.GlobalPreferences.instance(context);
        if (global.getPreferredLanguage() == null) global.setPreferredLanguage("zh_CN");
        if (global.getPreferredCountry() == null) global.setPreferredCountry("US");
        prefs = context.getSharedPreferences("custom_caption_api", Context.MODE_PRIVATE);
        CueStore.initialize(androidx.core.content.ContextCompat.getNoBackupFilesDir(context));
        TextService.initialize(androidx.core.content.ContextCompat.getNoBackupFilesDir(context),context.getCacheDir());
        debug = (context.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)!=0;
        CaptionNetwork.initialize(prefs.getBoolean("ipv4", true));
        AudioFilter.applyPreference();
    }

    static String label(String english, String chinese) {
        return "zh".equals(Locale.getDefault().getLanguage()) ? chinese : english;
    }

    public static String title() {
        return label("Subtitles, audio filters & IPv4", "字幕、原声筛选与 IPv4");
    }

    static EditText field(LinearLayout layout, String name, String key, String fallback) {
        TextView text = new TextView(layout.getContext());
        text.setText(name);
        layout.addView(text);
        EditText input = new EditText(layout.getContext());
        input.setSingleLine();
        input.setText(prefs.getString(key, fallback));
        layout.addView(input);
        return input;
    }

    static HttpUrl serviceBase(String value) {
        String base = value.trim().replaceAll("/+$", "");
        HttpUrl url = HttpUrl.parse(base);
        if (url == null || !url.username().isEmpty() || !url.password().isEmpty()
                || url.query() != null || url.fragment() != null) return null;
        if (!url.isHttps()) {
            String host = url.host();
            if (!host.matches("(10\\.|172\\.(1[6-9]|2[0-9]|3[01])\\.|192\\.168\\.).*")
                    || !host.matches("(0|[1-9][0-9]{0,2})(\\.(0|[1-9][0-9]{0,2})){3}")) return null;
            for (String part : host.split("\\.")) if (Integer.parseInt(part) > 255) return null;
        }
        return url;
    }

    static HttpUrl endpoint(String value) {
        HttpUrl url = serviceBase(value);
        return url == null || url.encodedPath().endsWith("/chat/completions") ? url
                : url.newBuilder().addPathSegments("chat/completions").build();
    }

    private static void languages(LinearLayout parent, String title, Set<String> selected) {
        Button button = new Button(parent.getContext());
        parent.addView(button);
        Runnable refresh = () -> button.setText(title + "  " + android.text.TextUtils.join(", ", selected));
        refresh.run();
        button.setOnClickListener(view -> {
            String[] codes = Locale.getISOLanguages();
            String[] labels = new String[codes.length];
            boolean[] checked = new boolean[codes.length];
            for (int index = 0; index < codes.length; index++) {
                labels[index] = new Locale(codes[index]).getDisplayLanguage() + " · " + codes[index];
                checked[index] = selected.contains(codes[index]);
            }
            new AlertDialog.Builder(parent.getContext()).setTitle(title)
                    .setMultiChoiceItems(labels, checked, (dialog, index, value) -> checked[index] = value)
                    .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                        selected.clear();
                        for (int index = 0; index < codes.length; index++) if (checked[index]) selected.add(codes[index]);
                        refresh.run();
                    }).setNegativeButton(android.R.string.cancel, null).show();
        });
    }

    public static void show(Context context) {
        show(context, false);
    }

    public static void welcome(android.app.Activity activity) {
        if (!activity.isFinishing() && !prefs.getBoolean("introduced", false)) show(activity, true);
    }

    static boolean configured() {
        return !prefs.getString("model", "").isEmpty()
                && endpoint(prefs.getString("base", "")) != null;
    }

    static Spinner choice(LinearLayout layout, String label, String[] options, int index) {
        TextView title = new TextView(layout.getContext());
        title.setText(label);
        layout.addView(title);
        Spinner spinner = new Spinner(layout.getContext());
        spinner.setAdapter(new ArrayAdapter<>(layout.getContext(),android.R.layout.simple_spinner_dropdown_item,options));
        spinner.setSelection(index);
        layout.addView(spinner);
        return spinner;
    }

    private static CheckBox option(LinearLayout layout, String key, String name, boolean initial) {
        CheckBox box = new CheckBox(layout.getContext());
        box.setText(name);
        box.setChecked(prefs.getBoolean(key,initial));
        layout.addView(box);
        return box;
    }

    private static void advanced(Context context) {
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        LinearLayout layout = new LinearLayout(context instanceof CaptionActivity ? context : builder.getContext());
        layout.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(layout.getContext());
        scroll.addView(layout);
        CheckBox contextAware = new CheckBox(layout.getContext());
        contextAware.setText(label("Summarize full subtitles, title and description", "发送完整字幕、视频标题和简介生成语境摘要"));
        contextAware.setChecked(prefs.getBoolean("context",true));
        layout.addView(contextAware);
        CheckBox metadata = new CheckBox(layout.getContext());
        metadata.setText(label("Translate visible titles, descriptions, channels and comments separately", "独立翻译可见标题、简介、频道和评论（不受 CC 控制）"));
        metadata.setChecked(prefs.getBoolean("metadata",false));
        layout.addView(metadata);
        CheckBox recut = option(layout,"recut",label("AI segmentation before translation","翻译前使用 AI 断句"),true);
        CheckBox hover = option(layout,"hover",label("Pause when hovering over subtitles","鼠标悬停字幕时暂停"),false);
        Transcript.button(layout,label("Glossary and CSV","术语管理与 CSV 导入导出"),() -> CaptionEditors.glossary(context));
        Transcript.button(layout,label("Prompt templates","提示词模板"),() -> CaptionEditors.templates(context));
        Transcript.button(layout,label("Request and batch queues","请求限流与批处理"),() -> CaptionEditors.queue(context));
        Runnable clear = () -> clearCache(context);
        CaptionEditors.Save save = () -> {
                    prefs.edit().putBoolean("context",contextAware.isChecked()).putBoolean("metadata",metadata.isChecked())
                            .putBoolean("recut",recut.isChecked()).putBoolean("hover",hover.isChecked()).apply();
                    CaptionTranslator.reload();
                    return true;
                };
        String heading = label("Translation settings","翻译设置");
        if (context instanceof CaptionActivity) {
            Transcript.button(layout,label("Clear cache","清除缓存"),clear);
            ((CaptionActivity)context).page(heading,scroll,save);
        } else {
            builder.setTitle(heading).setView(scroll)
                    .setNeutralButton(label("Clear cache","清除缓存"),(dialog,which) -> clear.run())
                    .setNegativeButton(android.R.string.cancel,null)
                    .setPositiveButton(android.R.string.ok,(dialog,which) -> save.apply()).show();
        }
    }

    static void clearCache(Context context) {
        new AlertDialog.Builder(context).setItems(new String[]{label("Segmentation","仅断句"),label("All","全部缓存")},
                (menu,index) -> new AlertDialog.Builder(context).setMessage(label("Clear the selected cache?","确认清除所选缓存？"))
                        .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok,(confirm,button) -> {
                            Toast.makeText(context,label("Clearing…","正在清理…"),Toast.LENGTH_SHORT).show();
                            TextService.clear(index==0 ? "segmentation-" : "",result -> {
                                Toast.makeText(context,result==null ? label("Clear failed","清理失败") : label("Cleared","已清理"),Toast.LENGTH_SHORT).show();
                                CaptionTranslator.reload();
                            });
                        }).show()).show();
    }

    static void show(Context context, boolean first) {
        boolean tv = context instanceof CaptionActivity;
        if (!tv && CaptionActivity.open(context,first)) return;
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        Context theme = tv ? context : builder.getContext();
        ScrollView scroll = new ScrollView(theme);
        LinearLayout layout = new LinearLayout(theme);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(18 * theme.getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);
        scroll.addView(layout);
        CheckBox ipv4 = new CheckBox(theme);
        ipv4.setText(label("IPv4 only (restart app)", "仅用 IPv4（重启应用生效）"));
        ipv4.setChecked(prefs.getBoolean("ipv4", true));
        Set<String> prefer = new HashSet<>(prefs.getStringSet("prefer", Collections.singleton("en")));
        Set<String> block = new HashSet<>(prefs.getStringSet("block", Collections.emptySet()));
        CheckBox strict = new CheckBox(theme);
        strict.setText(label("Only preferred languages (hide unknown audio)", "严格过滤（只保留偏好语言，隐藏未知）"));
        strict.setChecked(prefs.getBoolean("strict", false));
        CheckBox enabled = new CheckBox(theme);
        enabled.setText(label("Enable subtitles for each video", "播放新视频时开启字幕"));
        enabled.setChecked(prefs.getBoolean("enabled", true));
        layout.addView(enabled);
        Spinner mode = new Spinner(theme);
        mode.setAdapter(new ArrayAdapter<>(theme, android.R.layout.simple_spinner_dropdown_item,
                new String[]{label("Original only", "仅原文"), label("Bilingual", "双语字幕"),
                        label("Translation", "仅译文")}));
        mode.setSelection(prefs.getInt("mode", 1));
        layout.addView(mode);
        CheckBox punctuate = new CheckBox(theme);
        punctuate.setText(label("AI punctuation only (original mode)", "AI 断句（仅原文模式，不翻译）"));
        punctuate.setChecked(prefs.getBoolean("punctuate", false));
        layout.addView(punctuate);
        mode.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            public void onItemSelected(android.widget.AdapterView<?> parent, android.view.View view, int index, long id) {
                punctuate.setVisibility(index == 0 ? android.view.View.VISIBLE : android.view.View.GONE);
            }
            public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });
        if (!first) Transcript.button(layout,CaptionStyle.title(),() -> CaptionStyle.edit(context));
        TextView note = new TextView(theme);
        note.setText(label("Only your AI service translates. Without it, originals are shown. Context includes full captions, title and description. HTTP exposes keys and text.",
                "仅使用自定义 AI 翻译，未配置时显示原文。默认发送完整字幕、标题和简介生成摘要，可关闭。不发送音频。HTTP 明文传输密钥和文本，仅限可信局域网。"));
        layout.addView(note);
        Spinner protocol = choice(layout,label("API protocol","接口协议"),AiProtocol.labels(),AiProtocol.current().ordinal());
        EditText base = field(layout, label("API base URL","接口基址"), "base", "");
        EditText model = field(layout, label("Model", "模型"), "model", "");
        EditText key = field(layout, label("API Key","接口密钥"), "key", "");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText target = field(layout, label("Target language (zh-Hans, en, ja…)", "目标语言（简体中文、en、ja 等）"), "target", "简体中文");
        if (!first) {
            Button settings = new Button(theme);
            settings.setText(label("Translation, glossary and queue","翻译、术语表与队列"));
            settings.setOnClickListener(view -> advanced(context));
            layout.addView(settings);
            Button sidebar = new Button(theme);
            sidebar.setText(label("Transcript, summary and export","字幕列表、总结与导出"));
            sidebar.setOnClickListener(view -> Transcript.show(context));
            layout.addView(sidebar);
            languages(layout, label("Prefer original audio", "优先原声语言"), prefer);
            languages(layout, label("Block (takes priority)", "屏蔽原声语言（优先生效）"), block);
            layout.addView(strict);
            layout.addView(ipv4);
        }
        CaptionEditors.Save save = () -> {
            String address = base.getText().toString().trim();
            String modelName = model.getText().toString().trim();
            String language = target.getText().toString().trim();
            int selected = mode.getSelectedItemPosition();
            if (strict.isChecked() && (prefer.isEmpty() || block.containsAll(prefer))) {
                Toast.makeText(context, label("Select an unblocked language", "请至少选择一种未屏蔽的偏好语言"),
                        Toast.LENGTH_LONG).show();
                return false;
            }
            boolean needsAI = selected == 0 && punctuate.isChecked();
            if ((selected != 0 && language.isEmpty()) || ((needsAI || !address.isEmpty() || !modelName.isEmpty())
                    && (endpoint(address) == null || modelName.isEmpty()))) {
                Toast.makeText(context, label("Check HTTPS or private IPv4 HTTP URL, model and language", "请检查 HTTPS 或私有 IPv4 HTTP 地址、模型和目标语言"),
                        Toast.LENGTH_LONG).show();
                return false;
            }
            String service = AiProtocol.values()[protocol.getSelectedItemPosition()].id;
            if (!address.equals(prefs.getString("base","")) || !service.equals(AiProtocol.current().id)) {
                prefs.edit().remove("aiHeaders").apply();
            }
            prefs.edit().putString("protocol",service).putString("base", address).putString("model", modelName)
                    .putBoolean("introduced", true).putBoolean("enabled", enabled.isChecked())
                    .putBoolean("punctuate", punctuate.isChecked()).remove("source")
                    .putStringSet("prefer", prefer).putStringSet("block", block).putBoolean("strict", strict.isChecked())
                    .putString("key", key.getText().toString().trim()).putString("target", language)
                    .putInt("mode", selected).putBoolean("ipv4", ipv4.isChecked()).apply();
            CaptionTranslator.reload();
            AudioFilter.applyPreference();
            if (ipv4.isChecked() != CaptionNetwork.ipv4Only()) {
                Toast.makeText(context, label("Restart the app to apply network changes", "请完全重启应用以应用网络设置"),
                        Toast.LENGTH_LONG).show();
            }
            return true;
        };
        String heading = first ? label("Set up subtitles", "首次字幕设置") : title();
        if (tv) {
            ((CaptionActivity)context).page(heading,scroll,save);
            return;
        }
        AlertDialog dialog = builder.setTitle(heading).setView(scroll)
                .setNegativeButton(first ? label("Skip", "跳过") : context.getString(android.R.string.cancel),
                        (ignored, which) -> {
                            if (first) prefs.edit().putBoolean("introduced", true).apply();
                        }).setPositiveButton(android.R.string.ok, null).create();
        if (first) dialog.setOnCancelListener(ignored -> prefs.edit().putBoolean("introduced", true).apply());
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (save.apply()) dialog.dismiss();
        });
    }
}
