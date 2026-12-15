package com.liskovsoft.smartyoutubetv2.common.captions;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.*;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import java.util.*;
import static com.liskovsoft.smartyoutubetv2.common.captions.CaptionEditors.*;
import static com.liskovsoft.smartyoutubetv2.common.captions.CaptionSettings.*;

final class CaptionStyle {
    static final String[] FONTS={"system","Roboto","Noto Sans","Noto Serif","monospace"};
    final Line original=new Line("original"), translation=new Line("translation");
    int opacity=prefs.getInt("boxOpacity",0);
    float offset=prefs.getFloat("offset",0);
    boolean top=prefs.getBoolean("top",false);
    boolean below=prefs.getBoolean("below",false);
    boolean hide=prefs.getBoolean("hide",false);
    String custom=prefs.getString("customStyle","");

    static final class Line {
        final String key;
        int scale, weight, color, family;
        Line(String key) {
            this.key=key;
            scale=prefs.getInt(key+"Scale",100);
            weight=prefs.getInt(key+"Weight",key.equals("translation") ? 600 : 500);
            color=prefs.getInt(key+"Tint",Color.WHITE);
            family=prefs.getInt(key+"Family",2);
        }
        void save(SharedPreferences.Editor editor) {
            editor.putInt(key+"Scale",scale).putInt(key+"Weight",weight).putInt(key+"Tint",color).putInt(key+"Family",family);
        }
        void apply(TextView view,float size) {
            String face=new String[]{"sans-serif","sans-serif","sans-serif","serif","monospace"}[family];
            if (family==2 || family==3) {
                Typeface preferred=Typeface.create(FONTS[family],Typeface.NORMAL);
                if (!preferred.equals(Typeface.DEFAULT)) face=FONTS[family];
            }
            if (Build.VERSION.SDK_INT>=28) view.setTypeface(Typeface.create(Typeface.create(face,0),weight,false));
            else view.setTypeface(Typeface.create(weight<=300 ? "sans-serif-light" : weight==500 ? "sans-serif-medium" : face,weight>=600 ? 1 : 0));
            view.setTextColor(color);
            float pixels=size*scale/100f;
            view.setTextSize(TypedValue.COMPLEX_UNIT_PX,pixels);
            view.setLineSpacing(pixels*1.25f-view.getPaint().getFontSpacing(),1f);
        }
    }

    static final class Row extends TextView {
        boolean dashed;
        private final Paint dash=new Paint(Paint.ANTI_ALIAS_FLAG);
        Row(Context context) {
            super(context);
            setGravity(Gravity.CENTER);
            setIncludeFontPadding(false);
            setTextDirection(TEXT_DIRECTION_FIRST_STRONG);
            setPadding(0,0,0,0);
            setBackground(null);
        }
        protected void onDraw(Canvas canvas) {
            Layout textLayout=getLayout();
            if (textLayout!=null) {
                TextPaint paint=getPaint();
                int color=paint.getColor();
                Paint.Style style=paint.getStyle();
                Paint.Join join=paint.getStrokeJoin();
                float width=paint.getStrokeWidth();
                canvas.save();
                canvas.translate(getCompoundPaddingLeft(),getTotalPaddingTop());
                paint.setColor(Color.BLACK);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setStrokeWidth(Math.max(2f,getTextSize()*0.12f));
                textLayout.draw(canvas);
                canvas.restore();
                paint.setColor(color);
                paint.setStyle(style);
                paint.setStrokeJoin(join);
                paint.setStrokeWidth(width);
            }
            super.onDraw(canvas);
            Layout layout=getLayout();
            if (!dashed || layout==null) return;
            dash.setColor(getCurrentTextColor());
            dash.setStrokeWidth(Math.max(1,getTextSize()/24));
            dash.setPathEffect(new DashPathEffect(new float[]{getTextSize()/5,getTextSize()/8},0));
            for (int line=0; line<layout.getLineCount(); line++) {
                float baseline=Math.min(getHeight()-dash.getStrokeWidth(),layout.getLineBaseline(line)+getTextSize()/5);
                canvas.drawLine(layout.getLineLeft(line),baseline,layout.getLineRight(line),baseline,dash);
            }
        }
        void blur(boolean hide) {
            setLayerType(hide ? LAYER_TYPE_SOFTWARE : LAYER_TYPE_NONE,null);
            getPaint().setMaskFilter(hide ? new BlurMaskFilter(Math.max(1,getTextSize()/4),BlurMaskFilter.Blur.NORMAL) : null);
            invalidate();
        }
    }

    static final class Box extends LinearLayout {
        final Row source, target;
        boolean masked;
        Box(Context context) {
            super(context);
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER);
            source=new Row(context);
            target=new Row(context);
            addView(target);
            addView(source);
        }
        void render(CaptionStyle style,float size,String main,String translated,boolean pending,boolean reveal) {
            int pad=Math.round(size*0.5f);
            int vertical=Math.round(size*0.375f);
            setPadding(pad,vertical,pad,vertical);
            GradientDrawable background=new GradientDrawable();
            background.setColor(Math.round(255*style.opacity/100f)<<24);
            background.setCornerRadius(size/4);
            setBackground(background);
            style.original.apply(source,size);
            style.translation.apply(target,size);
            boolean below=style.below;
            if ((getChildAt(0)==source)!=below) bringChildToFront(below ? target : source);
            source.setText(main);
            target.setText(translated);
            source.setVisibility(main.isEmpty() ? GONE : VISIBLE);
            target.setVisibility(translated.isEmpty() ? GONE : VISIBLE);
            for (int index=0; index<2; index++) {
                LayoutParams params=(LayoutParams)getChildAt(index).getLayoutParams();
                params.topMargin=index==1 && !main.isEmpty() && !translated.isEmpty() ? pad : 0;
            }
            Set<String> effects=effects(style.custom);
            source.setAlpha(effects.contains("dimOriginal") ? 0.6f : 1f);
            target.dashed=!pending && effects.contains("dashedTranslation");
            target.setAlpha(pending ? 0.75f : 1f);
            if (pending) target.setTypeface(Typeface.DEFAULT);
            masked=!pending && !translated.isEmpty() && (effects.contains("blurTranslation") ||
                    style.hide && !main.isEmpty());
            target.blur(masked && !reveal);
            setVisibility(main.isEmpty() && translated.isEmpty() ? GONE : VISIBLE);
            requestLayout();
        }
    }

    static Set<String> effects(String value) {
        Set<String> result=new HashSet<>();
        for (String option : value.split("[,;\\s]+")) {
            if (option.isEmpty()) continue;
            if (!option.equals("blurTranslation") && !option.equals("dashedTranslation") && !option.equals("dimOriginal"))
                throw new IllegalArgumentException(option);
            result.add(option);
        }
        return result;
    }

    static String title() {
        return label("Subtitle position and style","字幕位置与样式");
    }

    static int controlReserve(int height,int buttonTop) {
        if (buttonTop<=0 || buttonTop>=height) return Math.round(height*0.4f);
        return Math.min(height,height-buttonTop+Math.round(height*0.02f));
    }

    static float position(boolean top,float offset,int height,int size,int controls) {
        float available=Math.max(0,height-size-controls);
        float distance=height*offset/100f;
        return Math.max(0,Math.min(available,top ? distance : available-distance));
    }

    static int dragOffset(float center,int height,int size) {
        float distance=Math.min(center,height-center)-size/2f;
        return height<=0 ? 0 : Math.max(0,Math.round(100*distance/height));
    }

    static void edit(Context context) {
        CaptionStyle draft=new CaptionStyle();
        LinearLayout panel=panel(context);
        LinearLayout content=new LinearLayout(panel.getContext());
        content.setOrientation(LinearLayout.VERTICAL);
        FrameLayout screen=new FrameLayout(panel.getContext());
        screen.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff293e57,0xff65899a,0xff344861}));
        android.util.DisplayMetrics metrics=context.getResources().getDisplayMetrics();
        content.addView(screen,new LinearLayout.LayoutParams(-1,Math.round(Math.min(180*metrics.density,metrics.heightPixels*0.25f))));
        ScrollView scroll=new ScrollView(panel.getContext());
        scroll.addView(panel);
        content.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        Box preview=new Box(panel.getContext());
        screen.addView(preview,new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.CENTER_HORIZONTAL));
        Runnable place=() -> preview.setTranslationY(position(draft.top,draft.offset,screen.getHeight(),preview.getHeight(),0));
        preview.addOnLayoutChangeListener((view,left,top,right,bottom,oldLeft,oldTop,oldRight,oldBottom) -> place.run());
        screen.addOnLayoutChangeListener((view,left,top,right,bottom,oldLeft,oldTop,oldRight,oldBottom) -> place.run());
        Runnable refresh=() -> {
            preview.render(draft,16*metrics.density,"One small step.","迈出一小步。",false,false);
            place.run();
        };
        refresh.run();
        List<Runnable> reset=new ArrayList<>();
        Spinner edge=choice(panel,label("Anchor · drag in the preview","位置基准 · 可在上方预览中拖动"),
                new String[]{label("Bottom","底部"),label("Top","顶部")},draft.top ? 1 : 0);
        edge.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onNothingSelected(AdapterView<?> parent) {}
            public void onItemSelected(AdapterView<?> parent,View view,int position,long id) {
                draft.top=position==1;
                place.run();
            }
        });
        reset.add(() -> edge.setSelection(0));
        SeekBar margin=slider(panel,label("Distance from edge (%)","距离边缘 (%)"),0,100,Math.round(draft.offset),0,reset,
                value -> { draft.offset=value; place.run(); });
        screen.setOnTouchListener((view,event) -> {
            if (event.getActionMasked()==MotionEvent.ACTION_CANCEL) return true;
            draft.top=event.getY()<view.getHeight()/2f;
            edge.setSelection(draft.top ? 1 : 0);
            draft.offset=dragOffset(event.getY(),view.getHeight(),preview.getHeight());
            margin.setProgress(Math.round(draft.offset));
            place.run();
            return true;
        });
        CheckBox order=new CheckBox(panel.getContext());
        order.setText(label("Translation below original","译文放在原文下方"));
        order.setChecked(draft.below);
        order.setOnCheckedChangeListener((button,checked) -> { draft.below=checked; refresh.run(); });
        panel.addView(order);
        CheckBox hide=new CheckBox(panel.getContext());
        hide.setText(label("Blur bilingual translations until revealed","双语学习时模糊译文，触摸或悬停时显示"));
        hide.setChecked(draft.hide);
        hide.setOnCheckedChangeListener((button,checked) -> { draft.hide=checked; refresh.run(); });
        panel.addView(hide);
        reset.add(() -> { order.setChecked(false); hide.setChecked(false); });
        Transcript.button(panel,label("Reset style and position","重置样式和位置"),() -> {
            for (Runnable action : reset) action.run();
            draft.offset=0;
            draft.top=false;
            refresh.run();
        });
        for (Line line : new Line[]{draft.translation,draft.original}) {
            String title=line==draft.original ? label("Original","原文") : label("Translation","译文");
            Spinner font=choice(panel,title,FONTS,line.family);
            font.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                public void onNothingSelected(AdapterView<?> parent) {}
                public void onItemSelected(AdapterView<?> parent,View view,int position,long id) { line.family=position; refresh.run(); }
            });
            reset.add(() -> font.setSelection(2));
            slider(panel,label("Scale (%)","字号 (%)"),30,150,line.scale,100,reset,value -> { line.scale=value; refresh.run(); });
            slider(panel,label("Weight","字重"),300,700,line.weight,line.key.equals("translation") ? 600 : 500,reset,value -> { line.weight=value; refresh.run(); });
            EditText color=input(panel,label("Color","颜色"),String.format(Locale.ROOT,"#%06X",line.color&0xffffff),false);
            reset.add(() -> color.setText("#FFFFFF"));
            watch(color,value -> {
                if (!value.matches("#[0-9A-Fa-f]{6}")) throw new IllegalArgumentException("#RRGGBB");
                line.color=Color.parseColor(value);
                refresh.run();
            });
        }
        slider(panel,label("Background (%)","黑色背景不透明度 (%)"),0,100,draft.opacity,0,reset,value -> { draft.opacity=value; refresh.run(); });
        EditText effects=input(panel,label("Custom effects","自定义效果，可组合"),draft.custom,true);
        reset.add(() -> effects.setText(""));
        watch(effects,value -> { effects(value); draft.custom=value; refresh.run(); });
        String[] options={"blurTranslation","dashedTranslation","dimOriginal"};
        String[] names={label("Blur translation","模糊译文"),label("Dashed underline","译文虚线"),label("Dim original","淡化原文")};
        for (int index=0; index<options.length; index++) {
            String option=options[index];
            Transcript.button(panel,names[index],() -> {
                if (effects.getError()!=null) return;
                Set<String> current=effects(value(effects));
                if (!current.add(option)) current.remove(option);
                effects.setText(TextUtils.join("\n",current));
            });
        }
        Save save=() -> {
            for (int index=0; index<panel.getChildCount(); index++) {
                View item=panel.getChildAt(index);
                if (item instanceof EditText && ((EditText)item).getError()!=null) { item.requestFocus(); return false; }
            }
            SharedPreferences.Editor editor=prefs.edit();
            draft.original.save(editor);
            draft.translation.save(editor);
            editor.putInt("boxOpacity",draft.opacity).putBoolean("top",edge.getSelectedItemPosition()==1)
                    .putBoolean("below",draft.below).putBoolean("hide",draft.hide)
                    .putFloat("offset",draft.offset).putString("customStyle",draft.custom).apply();
            CaptionOverlay.restyle();
            return true;
        };
        if (context instanceof CaptionActivity) {
            ((CaptionActivity)context).page(title(),content,save);
            return;
        }
        android.app.AlertDialog dialog=new android.app.AlertDialog.Builder(panel.getContext()).setTitle(title()).setView(content)
                .setPositiveButton(android.R.string.ok,null).setNegativeButton(android.R.string.cancel,null).show();
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (save.apply()) dialog.dismiss();
        });
    }

    interface Update { void change(int value); }
    interface Change { void change(String value); }
    private static void watch(EditText field,Change listener) {
        field.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence text,int start,int count,int after) {}
            public void onTextChanged(CharSequence text,int start,int before,int count) {}
            public void afterTextChanged(Editable text) {
                try { listener.change(text.toString().trim()); field.setError(null); }
                catch (IllegalArgumentException invalid) { field.setError(label("Invalid value","格式有误")+" "+invalid.getMessage()); }
            }
        });
    }
    private static SeekBar slider(LinearLayout panel,String name,int minimum,int maximum,int initial,int standard,List<Runnable> reset,Update update) {
        TextView title=new TextView(panel.getContext());
        panel.addView(title);
        SeekBar bar=new SeekBar(panel.getContext());
        panel.addView(bar);
        bar.setMax(maximum-minimum);
        title.setText(name+"  "+initial);
        bar.setProgress(initial-minimum);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar view) {}
            public void onStopTrackingTouch(SeekBar view) {}
            public void onProgressChanged(SeekBar view,int amount,boolean user) {
                title.setText(name+"  "+(minimum+amount));
                update.change(minimum+amount);
            }
        });
        reset.add(() -> bar.setProgress(standard-minimum));
        return bar;
    }
}
