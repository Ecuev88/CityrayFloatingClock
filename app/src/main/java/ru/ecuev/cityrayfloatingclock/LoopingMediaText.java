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
    private float requestedSize;
    private int shadowWidth, shadowBlur, shadowX, shadowY, shadowColor;
    void setTextShadow(int width,int blur,int x,int y,int color){
        if(shadowWidth==width&&shadowBlur==blur&&shadowX==x&&shadowY==y&&shadowColor==color)return;
        shadowWidth=width;shadowBlur=blur;shadowX=x;shadowY=y;shadowColor=color;
        setLayerType(android.graphics.Color.alpha(color)>0?LAYER_TYPE_SOFTWARE:LAYER_TYPE_NONE,null);
        fitSize();restart();
    }
    private void drawLine(Canvas c,float x,float y){
        int color=paint.getColor();
        if(android.graphics.Color.alpha(shadowColor)>0){
            paint.setColor(shadowColor);
            paint.setStyle(Paint.Style.FILL_AND_STROKE);
            paint.setStrokeWidth(2f*shadowWidth);
            paint.setStrokeJoin(Paint.Join.ROUND);
            if(shadowBlur>0)paint.setShadowLayer(shadowBlur,0,0,shadowColor);
            c.drawText(line,x+shadowX,y+shadowY,paint);
            paint.clearShadowLayer();paint.setStyle(Paint.Style.FILL);paint.setColor(color);
        }
        c.drawText(line,x,y,paint);
    }
    private ValueAnimator animator;
    LoopingMediaText(Context context){
        super(context);
        paint.setColor(0xFFFFFFFF);
        paint.setTypeface(android.graphics.Typeface.create("sans-serif-medium",0));
        requestedSize=14*getResources().getDisplayMetrics().scaledDensity;
        paint.setTextSize(requestedSize);
    }
    void setLine(CharSequence value){
        String next=value==null?"":value.toString();
        if(next.equals(line))return;
        line=next;
        restart();
        invalidate();
    }
    void setLineStyle(int sizeSp, int color, android.graphics.Typeface face) {
        float next=sizeSp*getResources().getDisplayMetrics().scaledDensity;
        boolean changed = paint.getTypeface() != face || requestedSize != next;
        if(changed){paint.setTypeface(face);requestedSize=next;fitSize();}
        paint.setColor(color);
        if (changed) restart();
        invalidate();
    }
    private int viewport(){ return Math.max(0,getWidth()-getPaddingLeft()-getPaddingRight()); }
    void setTextColor(int color){paint.setColor(color);invalidate();}
    void setTextSize(int sp){
        float next=sp*getResources().getDisplayMetrics().scaledDensity;
        if(requestedSize==next)return;
        requestedSize=next;fitSize();restart();invalidate();
    }
    void setSpeedDp(int dp){
        if(speedDp==dp)return;
        speedDp=Math.max(15,Math.min(130,dp));restart();
    }
    @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){
        super.onSizeChanged(w,h,oldw,oldh);
        fitSize();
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
        drawLine(canvas,getPaddingLeft()-offset,baseline);
        if(contentWidth>viewport()){
            float cycle=contentWidth+viewport();
            drawLine(canvas,getPaddingLeft()+cycle-offset,baseline);
        }
        canvas.restoreToCount(save);
    }
    private void fitSize(){
        paint.setTextSize(requestedSize);
        Paint.FontMetrics f=paint.getFontMetrics();
        float needed=f.descent-f.ascent;
        float available=getHeight();
        if(android.graphics.Color.alpha(shadowColor)>0)
            available-=Math.min(available*.45f,2*(shadowWidth+shadowBlur+Math.abs(shadowY)));
        if(available>0&&needed>available&&needed>0)
            paint.setTextSize(requestedSize*available/needed);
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
