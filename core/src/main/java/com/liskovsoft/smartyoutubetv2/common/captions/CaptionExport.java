package com.liskovsoft.smartyoutubetv2.common.captions;

import android.app.AlertDialog;
import android.content.Context;
import android.widget.Toast;
import com.liskovsoft.smartyoutubetv2.common.captions.Timeline.Cue;
import com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView;
import java.io.*;
import java.util.*;
import static com.liskovsoft.smartyoutubetv2.common.captions.CaptionSettings.*;

final class CaptionExport {
    private static CaptionExport active;
    private final List<Cue> source=CaptionTranslator.raw, output=new ArrayList<>();
    private static final java.util.concurrent.Executor files=java.util.concurrent.Executors.newSingleThreadExecutor();
    private File pending;
    private int position,number;
    private final TranslationSession session;
    private final AlertDialog dialog;
    private final int mode;
    private final boolean below=prefs.getBoolean("below",false);
    private final String video=CaptionSession.videoId;
    private int cursor, running, completed;

    static void cancel() {
        if (active!=null) active.dialog.dismiss();
    }

    static void cancelTranslation() {
        if (active!=null && active.mode!=0) cancel();
    }

    static void choose(Context context) {
        if (active!=null || CaptionTranslator.raw.isEmpty()) return;
        String[] options={label("Original","原文"),label("Translated","译文"),label("Bilingual","双语")};
        new AlertDialog.Builder(context).setTitle("SRT").setItems(options,(menu,which) -> {
            if (active!=null || CaptionTranslator.raw.isEmpty()) return;
            if (which==0) {
                new CaptionExport(context,0).start();
                return;
            }
            if (!CaptionSession.active() || !configured() || prefs.getInt("mode",1)==0) {
                Toast.makeText(context,label("Enable CC and AI translation first","请先开启 CC 并配置 AI 翻译"),Toast.LENGTH_LONG).show();
                return;
            }
            if (TranslationRules.same(CaptionTranslator.language,prefs.getString("target","简体中文"))) {
                Toast.makeText(context,label("Same language. Save original instead.","语言相同，请导出原文"),Toast.LENGTH_LONG).show();
                return;
            }
            List<Cue> track=CaptionTranslator.raw;
            new AlertDialog.Builder(context).setMessage(label("Translate all captions? API charges may apply.","翻译整条字幕并导出？可能产生 API 费用。"))
                    .setNegativeButton(android.R.string.cancel,null).setPositiveButton(android.R.string.ok,(prompt,button) -> {
                        if (active==null && track==CaptionTranslator.raw && CaptionSession.active()) new CaptionExport(context,which).start();
                    }).show();
        }).show();
    }

    private CaptionExport(Context context,int mode) {
        this.mode=mode;
        PlaybackView player=CaptionSession.playback.get();
        session=new TranslationSession(new TextService.Scope(),CaptionTranslator.language,source,player==null ? null : player.getVideo());
        dialog=new AlertDialog.Builder(context).setTitle("SRT").setMessage("…").setNegativeButton(android.R.string.cancel,null).create();
        dialog.setOnDismissListener(ignored -> {
            session.cancel();
            File discarded=pending;
            if (discarded!=null) files.execute(discarded::delete);
            if (active==this) active=null;
        });
    }

    private void start() {
        active=this;
        dialog.show();
        try {
            pending=File.createTempFile("subtitles-", ".part",dialog.getContext().getCacheDir());
        } catch (IOException failure) { fail(); return; }
        if (mode==0) segment();
        else session.summarize(this::segment);
    }

    private boolean valid() {
        return active==this && dialog.isShowing() && Objects.equals(video,CaptionSession.videoId);
    }

    private void fail() {
        dialog.dismiss();
        Toast.makeText(dialog.getContext(),label("Incomplete captions. No file written.","字幕不完整，未生成文件"),Toast.LENGTH_LONG).show();
    }

    static int boundary(List<Cue> source, int start, int width) {
        return Timeline.boundary(source,start,width);
    }

    private void segment() {
        if (!valid()) return;
        if (position>=source.size()) { save(); return; }
        dialog.setMessage(label("Processing · ","处理中 · ")+position+"/"+source.size());
        android.view.View view=dialog.getWindow().getDecorView();
        int start=position;
        files.execute(() -> {
            try {
                int end=boundary(source,start,60000);
                List<Cue> chunk=new ArrayList<>();
                for (Cue line:source.subList(start,end)) chunk.add(new Cue(line.start,line.end,line.text));
                view.post(() -> {
                    if (!valid()) return;
                    position=end;
                    process(chunk);
                });
            } catch (IllegalStateException missing) { view.post(() -> { if (valid()) fail(); }); }
        });
    }

    private void process(List<Cue> chunk) {
        if (mode==0 || CaptionTranslator.preSegmented) { append(chunk,chunk); return; }
        session.segment(chunk,session.recut,3,(lines,failed) -> {
            if (!valid()) return;
            if ((failed || !Segmentation.covers(chunk,lines)) && boundary(chunk,0,30000)<chunk.size()) {
                retry(chunk,0,new ArrayList<>());
                return;
            }
            append(chunk,lines);
        });
    }

    private void retry(List<Cue> chunk,int start,List<Cue> result) {
        if (!valid()) return;
        if (start==chunk.size()) { append(chunk,result); return; }
        int end=boundary(chunk,start,30000);
        List<Cue> sub=chunk.subList(start,end);
        session.segment(sub,true,3,(lines,failed) -> {
            if (failed || !Segmentation.covers(sub,lines)) append(chunk,session.optimizer.optimize(chunk));
            else {
                result.addAll(lines);
                retry(chunk,end,result);
            }
        });
    }

    private void append(List<Cue> chunk,List<Cue> result) {
        output.addAll(Segmentation.covers(chunk,result) && Segmentation.retainsWords(chunk,result) ? result : chunk);
        cursor=completed=0;
        if (mode==0) flush();
        else translate();
    }

    private void flush() {
        File file=pending;
        android.view.View view=dialog.getWindow().getDecorView();
        files.execute(() -> {
            try (Writer writer=new BufferedWriter(new OutputStreamWriter(new FileOutputStream(file,true),"UTF-8"))) {
                number=writeRows(writer,output,mode,below,number);
            } catch (IOException error) {
                view.post(() -> { if (valid()) fail(); });
                return;
            }
            view.post(() -> {
                if (!valid()) return;
                output.clear();
                segment();
            });
        });
    }

    private void translate() {
        if (!valid()) return;
        dialog.setMessage(label("Translating · ","翻译中 · ")+position+"/"+source.size());
        if (completed==output.size()) { flush(); return; }
        while (running<2 && cursor<output.size()) {
            List<Cue> batch=new ArrayList<>();
            int chars=0;
            while (cursor<output.size() && batch.size()<session.count) {
                Cue line=output.get(cursor);
                if (!batch.isEmpty() && chars+line.text.length()>session.limit) break;
                chars+=line.text.length();
                batch.add(line);
                cursor++;
            }
            running++;
            session.translate(batch,3,() -> {
                if (!valid()) return;
                for (Cue line : batch) if (line.translated==null) { fail(); return; }
                completed+=batch.size();
                running--;
                translate();
            });
        }
    }

    static String filename(String title,String video,String suffix) {
        StringBuilder name=new StringBuilder();
        for (String input : new String[]{title,video,suffix}) {
            String value=input==null ? "" : input.replaceAll("[\\x00-\\x1f]","").replaceAll("[<>:\"/\\\\|?*\\s]+"," ").trim().replaceFirst("[. ]+$","");
            if (name.length()==0 && value.isEmpty()) value="video-subtitles";
            if (value.isEmpty()) continue;
            if (name.length()>0) name.append('-');
            name.append(value,0,Math.min(80,value.length()));
        }
        return name+".srt";
    }

    static String srt(List<Cue> lines,int mode,boolean below) {
        StringBuilder result=new StringBuilder();
        try {
            writeRows(result,lines,mode,below,0);
            return result.toString();
        } catch (IOException missing) { return ""; }
    }

    static int writeRows(Appendable result,List<Cue> lines,int mode,boolean below,int number) throws IOException {
        for (Cue line : lines) {
            if (mode!=0 && (line.translated==null || line.translated.trim().isEmpty())) throw new IOException();
            String text=mode==0 ? line.text : mode==1 ? line.translated : below ? line.text+"\n"+line.translated : line.translated+"\n"+line.text;
            text=text.replaceAll("(?m)^[ \\t]+|[ \\t]+$","").replaceAll("[\\r\\n]+","\n").trim();
            if (text.isEmpty()) continue;
            long start=Math.max(0,line.start);
            if (number>0) result.append("\n\n");
            result.append(String.valueOf(++number)).append('\n').append(Timeline.clock(start)).append(" --> ")
                    .append(Timeline.clock(Math.max(start+1,line.end))).append('\n').append(text);
        }
        return number;
    }

    private void save() {
        if (number==0) { fail(); return; }
        File finished=pending;
        pending=null;
        Context context=dialog.getContext();
        String name=filename(session.title,video,new String[]{"original","translated","bilingual"}[mode]);
        dialog.dismiss();
        write(context,name,null,"application/x-subrip",finished);
    }

    static void write(Context context,String name,String text,String mime) {
        write(context,name,text,mime,null);
    }

    private static void copy(OutputStream stream,String text,File file) throws IOException {
        if (file==null) { stream.write(text.getBytes("UTF-8")); return; }
        try (InputStream input=new FileInputStream(file)) {
            byte[] buffer=new byte[16384];
            int size;
            while ((size=input.read(buffer))!=-1) stream.write(buffer,0,size);
        }
    }

    private static void write(Context context,String name,String text,String mime,File sourceFile) {
        Context app=context.getApplicationContext();
        new Thread(() -> {
            String path;
            try {
                if (android.os.Build.VERSION.SDK_INT>=29) {
                    android.content.ContentResolver resolver=app.getContentResolver();
                    android.content.ContentValues values=new android.content.ContentValues();
                    values.put("_display_name",name);
                    values.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,android.os.Environment.DIRECTORY_DOWNLOADS+"/");
                    values.put("mime_type",mime);
                    values.put("is_pending",1);
                    android.net.Uri uri=resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
                    if (uri==null) throw new IOException();
                    try {
                        try (OutputStream stream=resolver.openOutputStream(uri)) {
                            if (stream==null) throw new IOException();
                            copy(stream,text,sourceFile);
                        }
                        values.clear();
                        values.put("is_pending",0);
                        if (resolver.update(uri,values,null,null)!=1) throw new IOException();
                    } catch (Exception failure) {
                        resolver.delete(uri,null,null);
                        throw failure;
                    }
                    path=android.os.Environment.DIRECTORY_DOWNLOADS+"/"+name;
                    try (android.database.Cursor row=resolver.query(uri,new String[]{"_display_name"},null,null,null)) {
                        if (row!=null && row.moveToFirst()) path=android.os.Environment.DIRECTORY_DOWNLOADS+"/"+row.getString(0);
                    } catch (RuntimeException ignored) {}
                } else {
                    File directory=app.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS);
                    if (directory==null) directory=app.getFilesDir();
                    File file=new File(directory,name);
                    if (file.exists()) file=new File(directory,System.currentTimeMillis()+"-"+name);
                    try (OutputStream stream=new FileOutputStream(file)) { copy(stream,text,sourceFile); }
                    catch (IOException error) { file.delete(); throw error; }
                    path=file.toString();
                }
            } catch (Exception failure) { path=label("Export failed","导出失败"); }
            finally { if (sourceFile!=null) sourceFile.delete(); }
            String message=path;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> Toast.makeText(app,message,Toast.LENGTH_LONG).show());
        }).start();
    }
}
