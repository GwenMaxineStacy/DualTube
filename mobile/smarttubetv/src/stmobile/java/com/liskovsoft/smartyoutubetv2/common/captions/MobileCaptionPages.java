package com.liskovsoft.smartyoutubetv2.common.captions;

import android.app.AlertDialog;
import android.content.Context;
import android.text.InputType;
import android.text.TextUtils;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.Toast;
import com.newtube.mobile.ui.settings.SettingsPageFragment;
import com.newtube.mobile.ui.settings.SettingsPages;
import com.newtube.mobile.ui.settings.SettingsRow;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import static com.liskovsoft.smartyoutubetv2.common.captions.CaptionSettings.*;

public final class MobileCaptionPages {
    public static SettingsPages.Page build(String id) {
        List<SettingsRow> rows=new ArrayList<>();
        String service=label("AI service","AI 服务");
        String translation=label("Translation settings","翻译设置");
        if ("ai_service".equals(id)) {
            SettingsRow.Choice<AiProtocol> protocols=SettingsRow.choice(label("API protocol","接口协议"));
            for (AiProtocol protocol:AiProtocol.values()) protocols.option(protocol.label,protocol);
            rows.add(protocols.bind(AiProtocol::current,protocol -> {
                if (protocol==AiProtocol.current()) return;
                prefs.edit().putString("protocol",protocol.id).remove("aiHeaders").apply();
                CaptionTranslator.reload();
            }));
            rows.add(fieldRow("base",label("API base URL","接口基址")));
            rows.add(fieldRow("model",label("Model","模型")));
            rows.add(fieldRow("key",label("API key","接口密钥")));
            rows.add(fieldRow("target",label("Target language","目标语言")));
            rows.add(SettingsRow.note(label("HTTP exposes keys and text. Only use trusted networks.",
                    "HTTP 会明文传输密钥和字幕，仅限可信局域网。未配置接口和模型时仅显示原文。")));
            return new SettingsPages.Page(service,rows);
        }
        if ("ai_translation".equals(id)) {
            rows.add(toggle("recut",label("Segment before translating","翻译前使用 AI 断句"),true));
            rows.add(toggle("context",label("Send captions, title and description for context","发送完整字幕、标题和简介生成语境摘要"),true));
            rows.add(toggle("metadata",label("Translate titles, descriptions, channels and comments independently","独立翻译标题、简介、频道和评论（不受 CC 控制）"),false));
            rows.add(toggle("hover",label("Pause on hover","鼠标悬停字幕时暂停"),false));
            rows.add(SettingsRow.action(label("Glossary and CSV","术语管理与 CSV 导入导出"),null,page -> CaptionEditors.glossary(page.requireActivity())));
            rows.add(SettingsRow.action(label("Prompts","提示词模板"),null,page -> CaptionEditors.templates(page.requireActivity())));
            rows.add(SettingsRow.action(label("Requests and batches","请求限流与批处理"),null,page -> CaptionEditors.queue(page.requireActivity())));
            rows.add(SettingsRow.action(label("Clear cache","清除缓存"),null,page -> clearCache(page.requireActivity())));
            return new SettingsPages.Page(translation,rows);
        }
        rows.add(SettingsRow.header(label("Captions","字幕")));
        rows.add(toggle("enabled",label("Enable on new videos","播放新视频时开启字幕"),true));
        rows.add(SettingsRow.<Integer>choice(label("Display mode","字幕类型"))
                .option(label("Original","仅原文"),0).option(label("Bilingual","双语字幕"),1)
                .option(label("Translation","仅译文"),2).bind(() -> prefs.getInt("mode",1),value -> {
                    prefs.edit().putInt("mode",value).apply();
                    CaptionTranslator.reload();
                }));
        rows.add(toggle("punctuate",label("AI punctuation in original mode","AI 断句（仅原文模式，不翻译）"),DEFAULT_ORIGINAL_PUNCTUATION));
        rows.add(SettingsRow.action(CaptionStyle.title(),null,page -> CaptionStyle.edit(page.requireActivity())));
        rows.add(SettingsRow.header(label("AI translation","AI 翻译")));
        rows.add(SettingsRow.page(service,() -> configured() ? prefs.getString("model","") : label("Not configured","尚未配置"),"ai_service"));
        rows.add(SettingsRow.page(translation,() -> label("Context, glossary and cache","上下文、术语表和缓存"),"ai_translation"));
        rows.add(SettingsRow.action(label("Transcript, summary and export","字幕列表、总结与导出"),null,page -> Transcript.show(page.requireActivity())));
        rows.add(SettingsRow.header(label("Content and network","内容与网络")));
        rows.add(languageRow("prefer",label("Preferred audio languages","优先原声语言")));
        rows.add(languageRow("block",label("Blocked audio languages","屏蔽原声语言（优先生效）")));
        rows.add(toggle("strict",label("Hide other and unknown languages","严格过滤（隐藏其他语言和未知语言）"),false));
        rows.add(toggle("ipv4",label("IPv4 only (restart required)","仅用 IPv4（重启应用生效）"),true));
        return new SettingsPages.Page(title(),rows);
    }

    private static SettingsRow toggle(String key,String name,boolean initial) {
        return SettingsRow.toggle(name,null,() -> prefs.getBoolean(key,initial),value -> {
            if ("strict".equals(key) && value && languages("block").containsAll(languages("prefer"))) return;
            prefs.edit().putBoolean(key,value).apply();
            if ("strict".equals(key)) AudioFilter.applyPreference();
            else if (!"ipv4".equals(key) && !"enabled".equals(key)) CaptionTranslator.reload();
        });
    }

    private static SettingsRow fieldRow(String key,String name) {
        boolean secret="key".equals(key);
        String fallback="target".equals(key) ? "简体中文" : "";
        return SettingsRow.action(0,name,() -> secret ? (prefs.getString(key,"").isEmpty() ? "" : "••••••••") : prefs.getString(key,fallback),page -> {
            Context context=page.requireActivity();
            EditText input=new EditText(context);
            input.setSingleLine();
            if (secret) input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
            input.setText(prefs.getString(key,fallback));
            AlertDialog dialog=new AlertDialog.Builder(context).setTitle(name).setView(input)
                    .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok,null).create();
            dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            dialog.show();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                String value=input.getText().toString().trim();
                if (("base".equals(key) && !value.isEmpty() && endpoint(value)==null) || ("target".equals(key) && value.isEmpty())) {
                    input.setError(label("Check input","请检查输入内容"));
                    return;
                }
                if ("base".equals(key) && !value.equals(prefs.getString(key,""))) {
                    prefs.edit().remove("aiHeaders").remove("key").apply();
                }
                prefs.edit().putString(key,value).apply();
                CaptionTranslator.reload();
                dialog.dismiss();
                page.rebuild();
            });
        });
    }

    private static Set<String> languages(String key) {
        return new HashSet<>(prefs.getStringSet(key,"prefer".equals(key) ? Collections.singleton("en") : Collections.emptySet()));
    }

    private static SettingsRow languageRow(String key,String title) {
        return SettingsRow.action(0,title,() -> TextUtils.join(", ",languages(key)),page -> choose(page,key,title));
    }

    private static void choose(SettingsPageFragment page,String key,String title) {
        Set<String> selected=languages(key);
        String[] codes=Locale.getISOLanguages(), names=new String[codes.length];
        boolean[] checks=new boolean[codes.length];
        for (int index=0;index<codes.length;index++) {
            names[index]=new Locale(codes[index]).getDisplayLanguage()+" · "+codes[index];
            checks[index]=selected.contains(codes[index]);
        }
        new AlertDialog.Builder(page.requireActivity()).setTitle(title)
                .setMultiChoiceItems(names,checks,(dialog,index,on) -> {
                    if (on) selected.add(codes[index]); else selected.remove(codes[index]);
                }).setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok,(dialog,which) -> {
                    Set<String> preferred="prefer".equals(key) ? selected : languages("prefer");
                    Set<String> blocked="block".equals(key) ? selected : languages("block");
                    if (prefs.getBoolean("strict",false) && blocked.containsAll(preferred)) {
                        Toast.makeText(page.requireActivity(),label("Select an unblocked language","请至少选择一种未屏蔽的偏好语言"),Toast.LENGTH_LONG).show();
                        return;
                    }
                    prefs.edit().putStringSet(key,selected).apply();
                    AudioFilter.applyPreference();
                    page.rebuild();
                }).show();
    }
}
