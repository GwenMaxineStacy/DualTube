package com.liskovsoft.smartyoutubetv2.common.captions;

import android.app.AlertDialog;
import android.content.Context;
import android.text.*;
import android.view.*;
import android.widget.*;
import com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView;
import com.liskovsoft.smartyoutubetv2.common.captions.Timeline.Cue;
import java.util.*;
import static com.liskovsoft.smartyoutubetv2.common.captions.CaptionSettings.*;

final class Transcript {

    static Button button(LinearLayout parent,String name,Runnable action) {
        Button button=new Button(parent.getContext());
        button.setText(name);
        button.setOnClickListener(view -> action.run());
        if (parent.getOrientation()==LinearLayout.HORIZONTAL) parent.addView(button,new LinearLayout.LayoutParams(0,-2,1));
        else parent.addView(button);
        return button;
    }

    static void show(Context context) {
        AlertDialog.Builder builder=new AlertDialog.Builder(context);
        LinearLayout panel=new LinearLayout(builder.getContext());
        panel.setOrientation(LinearLayout.VERTICAL);
        ListView list=new ListView(panel.getContext());
        LinearLayout toolbar=new LinearLayout(panel.getContext());
        panel.addView(toolbar);
        boolean[] follow={true};
        int[] current={-1};
        Button back=button(toolbar,label("Current","回到当前"),() -> {
            follow[0]=true;
            list.setSelection(Math.max(0,current[0]-1));
        });
        button(toolbar,label("Summary","视频总结"),() -> summary(context));
        button(toolbar,label("Save SRT","保存 SRT"),() -> CaptionExport.choose(context));
        Button empty=button(panel,"",SourceTrack::retry);
        panel.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        class Rows extends AbstractList<Cue> {
            List<Cue> items=Collections.emptyList();
            public int size() { return items.size(); }
            public Cue get(int index) { return items.get(index); }
        }
        Rows lines=new Rows();
        ArrayAdapter<Cue> adapter=new ArrayAdapter<Cue>(panel.getContext(),android.R.layout.simple_list_item_1,lines) {
            public View getView(int position, View recycled, ViewGroup parent) {
                TextView row=(TextView)super.getView(position,recycled,parent);
                Cue item=getItem(position);
                CharSequence body=CaptionSession.active() ? CaptionTranslator.styled(item) : item.text;
                String prefix=(position==current[0] ? "▶ " : "")+Timeline.clock(item.start)+"\n";
                row.setText(TextUtils.concat(prefix,body));
                return row;
            }
        };
        list.setAdapter(adapter);
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            public void onScrollStateChanged(AbsListView view,int state) {
                if (state==SCROLL_STATE_TOUCH_SCROLL) follow[0]=false;
            }
            public void onScroll(AbsListView view,int first,int count,int total) {}
        });
        list.setOnKeyListener((view,code,event) -> {
            if (code==KeyEvent.KEYCODE_DPAD_DOWN || code==KeyEvent.KEYCODE_DPAD_UP) follow[0]=false;
            return false;
        });
        list.setOnItemClickListener((parent,view,index,id) -> {
            PlaybackView player=CaptionSession.playback.get();
            if (player!=null) player.setPositionMs(lines.get(index).start);
            follow[0]=true;
        });
        AlertDialog dialog=builder.setTitle(label("Transcript","字幕列表")).setView(panel).setPositiveButton(android.R.string.ok,null).show();
        dialog.getWindow().setGravity(Gravity.END);
        dialog.getWindow().setLayout(Math.min(context.getResources().getDisplayMetrics().widthPixels,
                Math.round(480*context.getResources().getDisplayMetrics().density)),-1);
        String video=CaptionSession.videoId;
        if (CaptionTranslator.raw.isEmpty()) SourceTrack.retry();
        list.post(new Runnable() {
            public void run() {
                if (!dialog.isShowing()) return;
                if (!Objects.equals(video,CaptionSession.videoId)) { dialog.dismiss(); return; }
                lines.items=CaptionTranslator.transcript();
                empty.setVisibility(lines.isEmpty() ? View.VISIBLE : View.GONE);
                empty.setText(SourceTrack.state+" · "+label("Retry","重试"));
                back.setEnabled(!follow[0]);
                PlaybackView player=CaptionSession.playback.get();
                int next=player==null ? -1 : CaptionTranslator.transcriptIndex(player.getPositionMs());
                if (follow[0] && next>=0 && next!=current[0]) list.setSelection(Math.max(0,next-1));
                current[0]=next;
                adapter.notifyDataSetChanged();
                list.postDelayed(this,500);
            }
        });
    }

    private static void summary(Context context) {
        if (!configured() || !CaptionSession.active() || CaptionTranslator.raw.isEmpty()) {
            Toast.makeText(context,label("Enable CC and configure AI first","请先开启 CC、配置 AI 并加载字幕"),Toast.LENGTH_LONG).show();
            return;
        }
        TextService.Scope scope=new TextService.Scope();
        String video=CaptionSession.videoId;
        ScrollView scroll=new ScrollView(context);
        TextView answer=new TextView(context);
        answer.setPadding(32,16,32,16);
        answer.setTextIsSelectable(true);
        scroll.addView(answer);
        AlertDialog dialog=new AlertDialog.Builder(context).setTitle(label("Video summary","视频总结")).setView(scroll)
                .setNeutralButton(label("Retry","重试"),null).setNegativeButton(android.R.string.cancel,null).show();
        dialog.setOnDismissListener(ignored -> scope.cancel());
        String prompt="Summarize this video as concise Markdown study notes in "+prefs.getString("target","简体中文")+
                ". No title. Use section headings, key ideas and examples.";
        Runnable run=() -> {
            scope.cancel();
            answer.setText("…");
            TextService.transcript(scope,CaptionTranslator.raw,true,data -> {
            if (data==null) { answer.setText(label("Failed","生成失败")); return; }
            String key=TextService.key("study",prompt,data);
            TextService.read(scope,key,hit -> {
                if (hit!=null) { render(answer,hit); return; }
                TextService.request(scope,1,prompt,data,data.length(),partial -> render(answer,partial),(code,value) -> {
                    if (value==null) answer.setText(label("Failed · ","生成失败 · ")+code);
                    else {
                        TextService.store(key,value);
                        render(answer,value);
                    }
                });
            });
            });
        };
        dialog.getButton(-3).setOnClickListener(view -> run.run());
        answer.post(new Runnable() {
            public void run() {
                if (!dialog.isShowing()) return;
                if (!Objects.equals(video,CaptionSession.videoId) || !CaptionSession.active()) dialog.dismiss();
                else answer.postDelayed(this,300);
            }
        });
        run.run();
    }

    private static void render(TextView view,String text) {
        String safe=TextUtils.htmlEncode(TranslationRules.noHeading(text));
        view.setText(Html.fromHtml(safe.replaceAll("(?m)^#{1,6} (.+)$","<b>$1</b>").replaceAll("\\*\\*(.+?)\\*\\*","<b>$1</b>")
                .replaceAll("(?m)^[-*] ","• ").replace("\n","<br>")));
    }

}
