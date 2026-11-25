package ru.ecuev.cityrayfloatingclock;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import android.view.animation.LinearInterpolator;

/** Continuous conveyor marquee: all text leaves left, then reenters right. */
class LoopingMediaText extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.SUBPIXEL_TEXT_FLAG);
    private String line="";
    private float offset;
    private int speedDp=45;
    private ValueAnimator animator;
    LoopingMediaText(Context context){
        super(context);
        paint.setColor(0xFFFFFFFF);
        paint.setTypeface(android.graphics.Typeface.create("sans-serif-medium",0));
        paint.setTextSize(14*getResources().getDisplayMetrics().scaledDensity);
    }
    void setLine(CharSequence value){
        String next=value==null?"":value.toString();
        if(next.equals(line))return;
        line=next;
        restart();
        invalidate();
    }
    void setLineStyle(int sizeSp, int color, android.graphics.Typeface face) {
        boolean changed = paint.getTypeface() != face || paint.getTextSize() != sizeSp*getResources().getDisplayMetrics().scaledDensity;
        paint.setTypeface(face);
        paint.setTextSize(sizeSp*getResources().getDisplayMetrics().scaledDensity);
        paint.setColor(color);
        if (changed) restart();
        invalidate();
    }
    private int viewport(){ return Math.max(0,getWidth()-getPaddingLeft()-getPaddingRight()); }
    void setTextColor(int color){paint.setColor(color);invalidate();}
    void setTextSize(int sp){
        float next=sp*getResources().getDisplayMetrics().scaledDensity;
        if(paint.getTextSize()==next)return;
        paint.setTextSize(next);restart();invalidate();
    }
    void setSpeedDp(int dp){
        if(speedDp==dp)return;
        speedDp=Math.max(15,Math.min(130,dp));restart();
    }
    @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){
        super.onSizeChanged(w,h,oldw,oldh);
        restart();
    }
    @Override protected void onAttachedToWindow(){
        super.onAttachedToWindow();restart();
    }
    @Override protected void onVisibilityChanged(View changedView,int visibility){
        super.onVisibilityChanged(changedView,visibility);
        if(paint!=null){if(isShown() && getWindowVisibility()==VISIBLE) restart();else cancel();}
    }
    @Override protected void onWindowVisibilityChanged(int visibility){
        super.onWindowVisibilityChanged(visibility);
        if(paint!=null){if(visibility==VISIBLE && isShown()) restart();else cancel();}
    }
    @Override protected void onDetachedFromWindow(){
        cancel();super.onDetachedFromWindow();
    }
    @Override protected void onDraw(Canvas canvas){
        super.onDraw(canvas);
        if(line.isEmpty())return;
        Paint.FontMetrics f=paint.getFontMetrics();
        float baseline=(getHeight()-(f.ascent+f.descent))/2f;
        float contentWidth=paint.measureText(line);
        int save = canvas.save();
        canvas.clipRect(getPaddingLeft(),0,getWidth()-getPaddingRight(),getHeight());
        canvas.drawText(line,getPaddingLeft()-offset,baseline,paint);
        if(contentWidth>viewport()){
            float cycle=contentWidth+viewport();
            canvas.drawText(line,getPaddingLeft()+cycle-offset,baseline,paint);
        }
        canvas.restoreToCount(save);
    }
    private void cancel(){
        if(animator!=null){animator.removeAllUpdateListeners();animator.cancel();animator=null;}
    }
    private void restart(){
        cancel();offset=0;invalidate();
        if(viewport()<=0||line.isEmpty()||!isAttachedToWindow()||!isShown()||getWindowVisibility()!=VISIBLE)return;
        float textWidth=paint.measureText(line);
        if(textWidth<=viewport()){invalidate();return;}
        float cycle=textWidth+viewport();
        float pixelsPerSecond=speedDp*getResources().getDisplayMetrics().density;
        long duration=Math.max(1500L,Math.round(1000*cycle/pixelsPerSecond));
        animator=ValueAnimator.ofFloat(0f,cycle);
        animator.setDuration(duration);animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(a->{offset=(float)a.getAnimatedValue();invalidate();});
        animator.start();
    }
}
