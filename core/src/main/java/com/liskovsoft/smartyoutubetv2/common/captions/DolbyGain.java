package com.liskovsoft.smartyoutubetv2.common.captions;

import java.nio.ByteBuffer;

public final class DolbyGain {
    private static final int[] RATES={32,40,48,56,64,80,96,112,128,160,192,224,256,320,384,448,512,576,640};
    private ByteBuffer copy;
    private volatile float normalization = 1f;

    public void setGain(float gain) {
        normalization = gain > 0 && gain <= 2 ? gain : 1f;
    }

    public float pcmGain() {
        return normalization;
    }

    public ByteBuffer prepare(ByteBuffer input, boolean enhanced) {
        int change=Math.round((float)(20*Math.log10(normalization)));
        if (change==0 || input.remaining()<8 || input.remaining()>262144) return input;
        if (copy==null || copy.capacity()<input.limit()) copy=ByteBuffer.allocateDirect(input.limit());
        copy.clear().position(input.position());
        copy.order(input.order()).put(input.duplicate()).flip().position(input.position());
        int start=copy.position();
        while (start<copy.limit()) {
            int end=adjust(copy,start,enhanced,change);
            if (end<=start) return input;
            start=end;
        }
        return copy;
    }

    private static int adjust(ByteBuffer data,int start,boolean enhanced,int change) {
        if (data.limit()-start<8 || bits(data,start,0,16)!=0x0b77) return -1;
        int version=bits(data,start,40,5);
        int size,offset;
        if (enhanced) {
            if (version<11 || version>16 || bits(data,start,16,5)!=0 || bits(data,start,36,3)==0) return -1;
            size=2*(bits(data,start,21,11)+1);
            offset=45;
        } else {
            int rate=bits(data,start,32,2), code=bits(data,start,34,6), mode=bits(data,start,48,3);
            if (version>10 || rate==3 || code>=38 || mode==0) return -1;
            int bitrate=RATES[code/2];
            size=rate==0 ? 4*bitrate : rate==2 ? 6*bitrate : 2*(320*bitrate/147+(code&1));
            offset=52+((mode&1)!=0 && mode!=1 ? 2 : 0)+((mode&4)!=0 ? 2 : 0)+(mode==2 ? 2 : 0);
        }
        int end=start+size;
        if (size<10 || end>data.limit()) return -1;
        int split=enhanced ? end : start+2*((size>>2)+(size>>4));
        if (crc(data,start+2,split)!=0 || !enhanced && crc(data,split,end)!=0) return -1;
        int original=bits(data,start,offset,5);
        if (original==0) return -1;
        int level=Math.max(1,Math.min(31,original+change));
        if (original==level) return end;
        for (int index=0;index<5;index++) {
            int pos=start+(offset+index)/8, mask=128>>((offset+index)%8);
            data.put(pos,(byte)((data.get(pos)&~mask)|((level&(16>>index))==0 ? 0 : mask)));
        }
        if (enhanced) {
            int check=crc(data,start+2,end-2);
            if (check==0x0b77) return -1;
            put(data,end-2,check);
        } else {
            int check=0;
            for (int pos=split-1;pos>=start+2;pos--) {
                for (int bit=0;bit<8;bit++) check=(check&1)==0 ? check>>>1 : ((check^0x8005)>>>1)|0x8000;
                if (pos>=start+4) check^=(data.get(pos)&255)<<8;
            }
            put(data,start+2,check);
        }
        return crc(data,start+2,end)==0 ? end : -1;
    }

    private static int bits(ByteBuffer data,int start,int offset,int count) {
        int value=0;
        for (int index=offset;index<offset+count;index++)
            value=(value<<1)|((data.get(start+index/8)>>(7-index%8))&1);
        return value;
    }

    private static void put(ByteBuffer data,int pos,int value) {
        data.put(pos,(byte)(value>>8));
        data.put(pos+1,(byte)value);
    }

    private static int crc(ByteBuffer data,int start,int end) {
        int check=0;
        for (int pos=start;pos<end;pos++) {
            check^=(data.get(pos)&255)<<8;
            for (int bit=0;bit<8;bit++) check=((check<<1)^((check&0x8000)==0 ? 0 : 0x8005))&65535;
        }
        return check;
    }
}
