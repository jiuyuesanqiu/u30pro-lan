package org.u30lan.client;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** A small set of scalable glyphs, drawn on a shared 24-unit grid. */
final class Symbol extends View {
    private final String name;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    Symbol(Context context,String name,int color) {
        super(context);
        this.name = name;
        p.setColor(color);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
    }
    private void line(Canvas c, float x,float y,float u,float v) { c.drawLine(x,y,u,v,p); }
    @Override protected void onDraw(Canvas c) {
        float s = Math.min(getWidth(), getHeight()) / 24f;
        c.translate((getWidth()-24*s)/2,(getHeight()-24*s)/2);
        c.scale(s,s);
        path.rewind();
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2);
        switch(name) {
            case "*":
                p.setStrokeWidth(2.6f);
                for (int i=0;i<3;i++) {
                    line(c,12,4,12,20);
                    c.rotate(60,12,12);
                }
                break;
            case "#":
                p.setStrokeWidth(2.2f);
                line(c,9.8f,3,6.8f,21); line(c,17.2f,3,14.2f,21);
                line(c,4,8.5f,21,8.5f); line(c,3,15.5f,20,15.5f);
                break;
            case "dial":
                p.setStyle(Paint.Style.FILL);
                for(int y=5;y<=19;y+=7) for(int x=5;x<=19;x+=7) c.drawCircle(x,y,2.7f,p);
                break;
            case "history":
                p.setStyle(Paint.Style.FILL);
                path.addCircle(12,12,10.5f,Path.Direction.CW);
                Path hands = new Path(), cutout=new Path();
                hands.moveTo(12,5.5f); hands.lineTo(12,12); hands.lineTo(16.2f,14.6f);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(1.85f);
                p.getFillPath(hands,cutout);
                path.op(cutout,Path.Op.DIFFERENCE);
                p.setStyle(Paint.Style.FILL);
                c.drawPath(path,p);
                break;
            case "sms":
                p.setStyle(Paint.Style.FILL);
                path.moveTo(4,22); path.quadTo(6,20,5.5f,18.5f);
                path.cubicTo(-3,13,1,2.2f,12,2.2f);
                path.cubicTo(27,2.2f,27,20.5f,12,20.5f);
                path.lineTo(9.5f,20.2f); path.quadTo(7,22,4,22);
                c.drawPath(path,p);
                break;
            case "wifi":
                p.setStrokeWidth(2.7f);
                for(float r: new float[]{15,10,5}) c.drawArc(12-r,20-r,12+r,20+r,-131,82,false,p);
                p.setStyle(Paint.Style.FILL); c.drawCircle(12,19.7f,1.7f,p);
                break;
            case "scan":
                for(int i=0;i<4;i++) {
                    line(c,3,3,8,3); line(c,3,3,3,8); c.rotate(90,12,12);
                }
                for(int x=7;x<=17;x+=5) for(int y=7;y<=17;y+=5) c.drawPoint(x,y,p);
                break;
            case "delete":
                p.setStrokeWidth(1.65f);
                path.moveTo(1,12); path.lineTo(7,5); path.lineTo(20,5);
                path.quadTo(23,5,23,8); path.lineTo(23,16); path.quadTo(23,19,20,19);
                path.lineTo(7,19); path.close();
                c.drawPath(path,p);
                line(c,11.5f,9,17.5f,15); line(c,11.5f,15,17.5f,9);
                break;
            case "avatar":
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(12,8,4.5f,p);
                path.moveTo(3,21); path.cubicTo(3,12,21,12,21,21);
                path.quadTo(12,23,3,21);
                c.drawPath(path,p);
                break;
            case "edit":
                p.setStrokeWidth(1.9f);
                path.moveTo(12,4); path.lineTo(6,4); path.quadTo(3,4,3,7);
                path.lineTo(3,18); path.quadTo(3,21,6,21); path.lineTo(17,21);
                path.quadTo(20,21,20,18); path.lineTo(20,12);
                c.drawPath(path,p);
                p.setStrokeWidth(3); line(c,10,14,18,6); line(c,20.5f,3.5f,21,3);
                break;
            case "back":
            case "next":
                if (name.equals("next")) c.rotate(180,12,12);
                p.setStrokeWidth(2.6f);
                line(c,15,4,7,12); line(c,7,12,15,20);
                break;
            case "close":
                p.setStrokeWidth(2.4f);
                line(c,5,5,19,19); line(c,19,5,5,19);
                break;
            case "send":
                p.setStrokeWidth(3);
                line(c,12,5,12,20); line(c,5,11,12,4); line(c,12,4,19,11);
                break;
            case "mic":
                c.drawRoundRect(9,2,15,14,3,3,p);
                c.drawArc(5,5,19,18,0,180,false,p); line(c,12,18,12,22); line(c,3,3,21,21);
                break;
            case "speaker":
                p.setStyle(Paint.Style.FILL);
                path.moveTo(2,9); path.lineTo(6,9); path.lineTo(12,4); path.lineTo(12,20);
                path.lineTo(6,15); path.lineTo(2,15); path.close(); c.drawPath(path,p);
                p.setStyle(Paint.Style.STROKE);
                c.drawArc(8,7,18,17,-55,110,false,p); c.drawArc(4,3,22,21,-55,110,false,p);
                break;
            case "end":
            case "phone":
                if ("end".equals(name)) c.rotate(135,12,12);
                p.setStyle(Paint.Style.FILL);
                path.moveTo(2,4); path.quadTo(5,0,7,2.5f); path.lineTo(10,6.5f);
                path.quadTo(11,8,9,10); path.quadTo(8,11,11,14);
                path.quadTo(13,16,14,15); path.quadTo(16,13,18,14.5f);
                path.lineTo(22,17.5f); path.quadTo(24,20,20,22);
                path.cubicTo(14,25,-1,10,2,4); c.drawPath(path,p);
                break;
        }
    }
}
