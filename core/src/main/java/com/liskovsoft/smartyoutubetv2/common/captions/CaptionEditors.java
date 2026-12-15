package com.liskovsoft.smartyoutubetv2.common.captions;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.widget.*;
import java.util.*;
import static com.liskovsoft.smartyoutubetv2.common.captions.CaptionSettings.*;
import static com.liskovsoft.smartyoutubetv2.common.captions.Transcript.button;

final class CaptionEditors {
    interface Save { boolean apply(); }

    static LinearLayout panel(Context context) {
        LinearLayout layout=new LinearLayout(context instanceof CaptionActivity ? context : new AlertDialog.Builder(context).getContext());
        layout.setOrientation(LinearLayout.VERTICAL);
        int padding=Math.round(16*context.getResources().getDisplayMetrics().density);
        layout.setPadding(padding,padding,padding,padding);
        return layout;
    }

    static Runnable show(LinearLayout layout,String title,Save save) {
        ScrollView scroll=new ScrollView(layout.getContext());
        scroll.addView(layout);
        if (layout.getContext() instanceof CaptionActivity) return ((CaptionActivity)layout.getContext()).page(title,scroll,save);
        AlertDialog dialog=new AlertDialog.Builder(layout.getContext()).setTitle(title).setView(scroll)
                .setPositiveButton(android.R.string.ok,null).setNegativeButton(android.R.string.cancel,null).show();
        dialog.getButton(-1).setOnClickListener(view -> { if (save.apply()) dialog.dismiss(); });
        return dialog::dismiss;
    }

    static EditText input(LinearLayout panel,String name,String value,boolean multiline) {
        TextView title=new TextView(panel.getContext());
        title.setText(name);
        panel.addView(title);
        EditText text=new EditText(panel.getContext());
        text.setSingleLine(!multiline);
        text.setText(value);
        panel.addView(text);
        return text;
    }

    static String value(EditText field) { return field.getText().toString().trim(); }

    static void queue(Context context) {
        LinearLayout layout=panel(context);
        EditText speed=input(layout,label("Requests per second","每秒请求数（支持小数）"),String.valueOf(prefs.getFloat("tokenRate",prefs.getInt("rate",8))),false);
        String[] keys={"capacity","parallel","batch","characters","timeout"};
        String[] names={label("Burst capacity","突发容量"),label("Concurrency","并发数"),label("Lines per batch","每批字幕数"),
                label("Characters per batch","每批字符上限"),label("Base timeout (5–180 seconds)","基础超时（5–180 秒）")};
        int[] defaults={20,2,4,1000,20};
        EditText[] inputs=new EditText[keys.length];
        for (int index=0; index<keys.length; index++) inputs[index]=input(layout,names[index],String.valueOf(prefs.getInt(keys[index],defaults[index])),false);
        button(layout,label("Reset defaults","恢复默认"),() -> {
            speed.setText("8");
            for (int index=0; index<keys.length; index++) inputs[index].setText(String.valueOf(defaults[index]));
        });
        show(layout,label("Queues","队列"),() -> {
            SharedPreferences.Editor save=prefs.edit();
            EditText current=speed;
            try {
                float rate=Float.parseFloat(value(speed));
                if (!(rate>=0.01f) || Float.isInfinite(rate)) throw new NumberFormatException();
                save.putFloat("tokenRate",rate);
                for (int index=0; index<keys.length; index++) {
                    current=inputs[index];
                    int amount=Integer.parseInt(value(current));
                    if (amount<1 || index==4 && (amount<5 || amount>180)) throw new NumberFormatException();
                    save.putInt(keys[index],amount);
                }
            } catch (NumberFormatException invalid) {
                current.setError(label("Check value","请检查数值"));
                current.requestFocus();
                return false;
            }
            save.apply();
            CaptionTranslator.reload();
            return true;
        });
    }

    static void glossary(Context context) {
        LinearLayout layout=panel(context);
        List<Glossary.Entry> entries=new ArrayList<>();
        String previous=prefs.getString("terms","");
        try { entries.addAll(Glossary.parse(previous)); }
        catch (IllegalArgumentException invalid) {
            EditText repair=input(layout,label("Correct invalid rows","请修正格式错误的词条"),previous,true);
            show(layout,label("Glossary","术语"),() -> {
                try { Glossary.parse(value(repair)); }
                catch (IllegalArgumentException bad) { repair.setError("CSV"); return false; }
                prefs.edit().putString("terms",value(repair)).apply();
                CaptionTranslator.reload();
                glossary(context);
                return true;
            });
            return;
        }
        LinearLayout rows=panel(context);
        Runnable refresh=new Runnable() {
            public void run() {
                rows.removeAllViews();
                for (Glossary.Entry entry : entries) {
                    LinearLayout row=new LinearLayout(rows.getContext());
                    CheckBox enabled=new CheckBox(rows.getContext());
                    enabled.setChecked(entry.enabled);
                    enabled.setOnCheckedChangeListener((view,state) -> entry.enabled=state);
                    row.addView(enabled);
                    button(row,entry.source+" → "+entry.target,() -> editEntry(context,entries,entry,this));
                    rows.addView(row);
                }
            }
        };
        button(layout,label("New entry","新增词条"),() -> editEntry(context,entries,null,refresh));
        button(layout,label("Import CSV text","粘贴导入 CSV"),() -> {
            LinearLayout editor=panel(context);
            EditText csv=input(editor,"source,target,language,scope,enabled,exact","",true);
            show(editor,label("Append entries","追加导入"),() -> {
                try { entries.addAll(Glossary.parse(value(csv))); }
                catch (IllegalArgumentException invalid) { csv.setError(label("Invalid CSV","CSV 格式有误")); return false; }
                refresh.run();
                return true;
            });
        });
        button(layout,label("Export CSV","导出 CSV"),() -> CaptionExport.write(context,"subtitle-glossary.csv",Glossary.csv(entries),"text/csv"));
        layout.addView(rows);
        refresh.run();
        show(layout,label("Glossary","术语表"),() -> {
            prefs.edit().putString("terms",Glossary.csv(entries)).apply();
            CaptionTranslator.reload();
            return true;
        });
    }

    private static void editEntry(Context context,List<Glossary.Entry> entries,Glossary.Entry existing,Runnable refresh) {
        LinearLayout layout=panel(context);
        Glossary.Entry item=existing==null ? new Glossary.Entry(new String[]{"",""}) : existing;
        EditText source=input(layout,label("Source","原词"),item.source,false);
        EditText target=input(layout,label("Translation","译名"),item.target,false);
        EditText language=input(layout,label("Target language (blank for all)","目标语言，留空不限"),item.language,false);
        EditText scope=input(layout,label("Video URL pattern","视频网址范围，* 为通配符"),item.scope,false);
        CheckBox exact=new CheckBox(layout.getContext());
        exact.setText(label("Case sensitive","区分大小写"));
        exact.setChecked(item.exact);
        layout.addView(exact);
        Runnable close=show(layout,label("Edit term","编辑术语"),() -> {
            if (value(source).isEmpty() || value(target).isEmpty()) {
                (value(source).isEmpty() ? source : target).setError(label("Required","必填"));
                return false;
            }
            item.source=value(source);
            item.target=value(target);
            item.language=value(language);
            item.scope=value(scope);
            item.exact=exact.isChecked();
            if (existing==null) entries.add(item);
            refresh.run();
            return true;
        });
        if (existing!=null) button(layout,label("Remove","删除"),() -> { entries.remove(item); refresh.run(); close.run(); });
    }

    static void templates(Context context) {
        LinearLayout layout=panel(context);
        String[] keys={"rules","content","translationPrompt","segmentPrompt"};
        String[] defaults={TranslationRules.RULES,TranslationRules.CONTENT,"",""};
        String[] labels={label("Rules","翻译规则"),label("Content","内容模板"),label("Extra instructions","补充要求"),label("Segmentation","断句指令")};
        Set<String> names=new TreeSet<>(prefs.getStringSet("templateNames",Collections.emptySet()));
        EditText name=input(layout,label("Template name","模板名称"),prefs.getString("templateName",""),false);
        EditText[] fields=new EditText[keys.length];
        button(layout,label("Load template","载入模板"),() -> new AlertDialog.Builder(context).setItems(names.toArray(new String[0]),(dialog,position) -> {
            String selected=names.toArray(new String[0])[position];
            name.setText(selected);
            for (int index=0; index<keys.length; index++) fields[index].setText(prefs.getString("template/"+selected+"/"+keys[index],defaults[index]));
        }).show());
        button(layout,label("Remove named template","移除当前名称的模板"),() -> { names.remove(value(name)); name.setText(""); });
        button(layout,label("Reset defaults","恢复默认"),() -> {
            name.setText("");
            for (int index=0; index<keys.length; index++) fields[index].setText(defaults[index]);
        });
        TextView tokens=new TextView(layout.getContext());
        tokens.setText("{{targetLanguage}}  {{webTitle}}  {{webDescription}}  {{videoSummary}}  {{input}}");
        tokens.setTextIsSelectable(true);
        layout.addView(tokens);
        for (int index=0; index<keys.length; index++) fields[index]=input(layout,labels[index],prefs.getString(keys[index],defaults[index]),true);
        show(layout,label("Prompts","提示词"),() -> {
            if (!value(fields[1]).contains("{{input}}")) { fields[1].setError("{{input}}"); return false; }
            String current=value(name);
            SharedPreferences.Editor save=prefs.edit().putString("templateName",current);
            if (!current.isEmpty()) names.add(current);
            for (String removed : prefs.getStringSet("templateNames",Collections.emptySet())) {
                if (!names.contains(removed)) for (String key : keys) save.remove("template/"+removed+"/"+key);
            }
            for (int index=0; index<keys.length; index++) {
                save.putString(keys[index],value(fields[index]));
                if (!current.isEmpty()) save.putString("template/"+current+"/"+keys[index],value(fields[index]));
            }
            save.putStringSet("templateNames",names).apply();
            CaptionTranslator.reload();
            return true;
        });
    }

}
