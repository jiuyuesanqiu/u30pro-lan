package org.u30lan.client;

import android.content.Context;
import android.graphics.*;
import android.view.View;

final class Symbol extends View {
    private final String name;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    Symbol(Context context,String name,int color) {
        super(context);
        this.name = name;
        p.setColor(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeWidth(1.8f);
    }
    @Override protected void onDraw(Canvas c) {
        float s = Math.min(getWidth(), getHeight()) / 24f;
        c.translate((getWidth()-24*s)/2,(getHeight()-24*s)/2);
        c.scale(s,s);
        switch(name) {
            case "dial":
                p.setStyle(Paint.Style.FILL);
                for(int y=5;y<=19;y+=7) for(int x=5;x<=19;x+=7) c.drawCircle(x,y,2,p);
                break;
            case "history":
                c.drawCircle(12,12,9,p);
                c.drawLine(12,6,12,12,p);
                c.drawLine(12,12,16,14,p);
                break;
            case "sms":
                Path bubble = new Path();
                bubble.moveTo(4,21);
                bubble.lineTo(5,17);
                bubble.cubicTo(-2,8,6,3,12,3);
                bubble.cubicTo(25,3,25,19,12,19);
                bubble.lineTo(9,18.5f);
                bubble.close();
                c.drawPath(bubble,p);
                c.drawLine(8,10,16,10,p);
                c.drawLine(8,13.5f,13,13.5f,p);
                break;
            case "wifi":
                for(float r: new float[]{16,11,6}) c.drawArc(12-r,20-r,12+r,20+r,-131,82,false,p);
                c.drawCircle(12,20,0.7f,p);
                break;
            case "paste":
                c.drawRoundRect(4,4,20,22,2,2,p);
                c.drawRoundRect(9,2,15,6,1,1,p);
                c.drawLine(8,11,16,11,p); c.drawLine(8,15,14,15,p);
                break;
            case "qr":
                c.drawRect(3,3,10,10,p); c.drawRect(14,3,21,10,p); c.drawRect(3,14,10,21,p);
                c.drawLine(14,14,17,14,p); c.drawLine(17,14,17,17,p);
                c.drawLine(14,18,14,21,p); c.drawLine(18,21,21,21,p); c.drawPoint(21,15,p);
                break;
            case "scan":
                for(int i=0;i<4;i++) {
                    c.drawLine(3,3,9,3,p); c.drawLine(3,3,3,9,p); c.rotate(90,12,12);
                }
                c.drawLine(6,12,18,12,p);
                break;
            case "delete":
                Path d = new Path();
                d.moveTo(2,12); d.lineTo(8,5); d.lineTo(22,5); d.lineTo(22,19); d.lineTo(8,19); d.close();
                c.drawPath(d,p);
                c.drawLine(12,9,18,15,p); c.drawLine(12,15,18,9,p);
                break;
            case "logo":
                c.drawLine(16,3,21,8,p); c.drawLine(14,7,17,10,p); c.drawPoint(13,12,p);
            case "end":
                if ("end".equals(name)) c.rotate(135,12,12);
            case "phone":
                p.setStyle(Paint.Style.FILL);
                Path h = new Path();
                h.moveTo(4,2); h.lineTo(8,2); h.lineTo(10,8); h.lineTo(7.5f,11);
                h.quadTo(9.5f,14.5f,13,16.5f); h.lineTo(16,14); h.lineTo(22,16);
                h.lineTo(22,20); h.quadTo(22,22,20,22); h.quadTo(4,20,2,4); h.quadTo(2,2,4,2);
                c.drawPath(h,p);
                break;
        }
    }
}
