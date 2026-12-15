package com.liskovsoft.smartyoutubetv2.common.captions;

import android.view.*;
import android.widget.*;
import com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView;

public final class CaptionOverlay extends FrameLayout {
    private static CaptionOverlay active;
    private final View host;
    private final View centerControl;
    private final CaptionStyle.Box box;
    private CaptionStyle style=new CaptionStyle();
    private String source="", translation="";
    private boolean pending, touched, moved, hovering, revealed;
    private float startY, startX;
    private int reserve;
    private final int[] location=new int[2];
    private static final Runnable conceal=() -> {
        if (active!=null) {
            active.revealed=false;
            active.paint();
        }
    };

    private CaptionOverlay(View view,View control) {
        super(view.getContext());
        host=view;
        centerControl=control;
        box=new CaptionStyle.Box(getContext());
        addView(box,new LayoutParams(-2,-2,Gravity.TOP|Gravity.CENTER_HORIZONTAL));
        box.setVisibility(GONE);
        box.addOnLayoutChangeListener((child,left,top,right,bottom,oldLeft,oldTop,oldRight,oldBottom) -> position());
    }

    static void attach(View view,View control) {
        if (active!=null && active.host==view) return;
        detach();
        if (!(view.getParent() instanceof ViewGroup)) return;
        ViewGroup parent=(ViewGroup)view.getParent();
        active=new CaptionOverlay(view,control);
        parent.addView(active,parent.indexOfChild(view)+1,new ViewGroup.LayoutParams(-1,-1));
    }

    static void detach() {
        CaptionOverlay previous=active;
        active=null;
        if (previous==null) return;
        previous.removeCallbacks(conceal);
        if (previous.getParent() instanceof ViewGroup) ((ViewGroup)previous.getParent()).removeView(previous);
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(conceal);
        if (active==this) CaptionTranslator.hover(false);
    }

    static void restyle() {
        if (active==null) return;
        active.style=new CaptionStyle();
        active.paint();
    }

    static void show(String source,String translation,boolean pending,boolean controls) {
        if (active==null) return;
        CaptionOverlay layer=active;
        layer.setVisibility(layer.host.getVisibility());
        int height=layer.getHeight();
        if (!layer.touched && !layer.hovering) {
            layer.reserve=controls ? layer.controlReserve(height) : 0;
            layer.position();
        }
        if (source.equals(layer.source) && translation.equals(layer.translation) && pending==layer.pending) return;
        boolean fade=layer.pending && !pending && !translation.isEmpty() && layer.source.equals(source);
        layer.source=source;
        layer.translation=translation;
        layer.pending=pending;
        layer.revealed=false;
        layer.removeCallbacks(conceal);
        layer.box.target.animate().cancel();
        layer.paint();
        if (fade) {
            layer.box.target.setAlpha(0);
            layer.box.target.animate().alpha(1).setDuration(150).start();
        }
    }

    private int controlReserve(int height) {
        if (centerControl==null || !centerControl.isShown() || centerControl.getHeight()==0) return Math.round(height*0.4f);
        getLocationOnScreen(location);
        int origin=location[1];
        centerControl.getLocationOnScreen(location);
        return CaptionStyle.controlReserve(height,location[1]-origin);
    }

    @Override protected void onMeasure(int widthSpec,int heightSpec) {
        int height=MeasureSpec.getSize(heightSpec);
        if (height>0 && height!=getHeight()) {
            box.render(style,height*0.03f,source,translation,pending,revealed || hovering || touched);
        }
        super.onMeasure(widthSpec,heightSpec);
        int max=Math.round(getMeasuredWidth()*0.9f);
        if (box.getMeasuredWidth()>max) box.measure(MeasureSpec.makeMeasureSpec(max,MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(getMeasuredHeight(),MeasureSpec.AT_MOST));
    }

    @Override protected void onSizeChanged(int width,int height,int oldWidth,int oldHeight) {
        super.onSizeChanged(width,height,oldWidth,oldHeight);
        position();
    }

    private void paint() {
        if (getHeight()==0) return;
        box.render(style,getHeight()*0.03f,source,translation,pending,revealed || hovering || touched);
        position();
    }

    private void position() {
        box.setTranslationY(CaptionStyle.position(style.top,style.offset,getHeight(),box.getHeight(),reserve));
    }

    private boolean contains(View view,MotionEvent event) {
        if (!view.isShown()) return false;
        view.getLocationOnScreen(location);
        float horizontal=event.getRawX()-location[0], vertical=event.getRawY()-location[1];
        return horizontal>=0 && horizontal<view.getWidth() && vertical>=0 && vertical<view.getHeight();
    }

    public static void hover(MotionEvent event) {
        if (active==null || !event.isFromSource(InputDevice.SOURCE_MOUSE)) return;
        boolean inside=event.getActionMasked()!=MotionEvent.ACTION_HOVER_EXIT && active.contains(active.box,event);
        if (active.hovering!=inside) {
            active.hovering=inside;
            CaptionTranslator.hover(inside);
            active.paint();
        }
    }

    public static boolean touch(MotionEvent event) {
        return active!=null && active.handle(event);
    }

    private boolean handle(MotionEvent event) {
        int action=event.getActionMasked();
        if (action==MotionEvent.ACTION_DOWN) {
            touched=box.masked && contains(box.target,event);
            if (!touched) return false;
            moved=false;
            startY=event.getRawY();
            startX=event.getRawX();
            if (box.masked) box.target.blur(false);
            return true;
        }
        if (!touched) return false;
        if (Math.hypot(event.getRawX()-startX,event.getRawY()-startY)>ViewConfiguration.get(getContext()).getScaledTouchSlop()) moved=true;
        if (action!=MotionEvent.ACTION_UP && action!=MotionEvent.ACTION_CANCEL) return true;
        touched=false;
        if (!moved && action==MotionEvent.ACTION_UP && box.masked) reveal();
        paint();
        return true;
    }

    private void reveal() {
        revealed=true;
        removeCallbacks(conceal);
        postDelayed(conceal,2500);
        paint();
    }

    public static boolean revealOnRemote(KeyEvent event) {
        if (event.getKeyCode()!=KeyEvent.KEYCODE_DPAD_CENTER || !event.isFromSource(InputDevice.SOURCE_DPAD)
                || active==null || !active.box.isShown() || !active.box.masked) return false;
        PlaybackView player=CaptionSession.playback.get();
        if (player==null || player.isControlsShown()) return false;
        if (event.getAction()==KeyEvent.ACTION_DOWN && event.getRepeatCount()==0) active.reveal();
        return true;
    }
}
