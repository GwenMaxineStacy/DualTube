package com.liskovsoft.smartyoutubetv2.common.captions;

import com.liskovsoft.smartyoutubetv2.common.captions.Timeline.Cue;
import java.io.*;
import java.util.*;

final class CueStore extends AbstractList<Cue> {
    static final int ROWS = 256, CHARS = 32768, WINDOW = 6;
    private static volatile File directory;
    private volatile boolean released;
    private final File file;
    private final List<Page> pages = new ArrayList<>();
    private final int count;
    final String identity;
    private int cached = -1;
    private List<Cue> buffer;

    private static final class Page {
        final long offset, time;
        final int first, end;
        Page(long offset, long time, int first, int end) {
            this.offset=offset;
            this.time=time;
            this.first=first;
            this.end=end;
        }
    }

    static void initialize(File root) {
        File folder=new File(root,"caption-pages");
        directory=folder;
        if (!folder.isDirectory() && !folder.mkdirs()) return;
        File[] stale=folder.listFiles();
        if (stale!=null) for (File item:stale) {
            if (item.getName().endsWith(".cues") && item.lastModified()<System.currentTimeMillis()-86400000L) item.delete();
        }
    }

    static List<Cue> store(List<Cue> source) {
        if (directory==null || source.isEmpty()) return source;
        try {
            return new CueStore(directory,source);
        } catch (IOException failure) {
            if (source.size()<=ROWS && boundary(source,0,60000)==source.size()) return source;
            throw new IllegalStateException("Cannot store subtitle track",failure);
        }
    }

    static void release(List<Cue> track) {
        if (track instanceof CueStore) {
            CueStore store=(CueStore)track;
            store.released=true;
            store.file.delete();
        }
    }

    static int boundary(List<Cue> lines,int start,int width) {
        int end=start+1, chars=lines.get(start).text.length();
        while (end<lines.size() && end-start<ROWS) {
            Cue next=lines.get(end);
            if (next.start-lines.get(start).start>=width || chars+next.text.length()>CHARS) break;
            chars+=next.text.length();
            end++;
        }
        return end;
    }

    CueStore(File folder,List<Cue> lines) throws IOException {
        count=lines.size();
        file=File.createTempFile("track-", ".cues",folder);
        int prefix=0;
        try (DataOutputStream out=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(file)))) {
            for (int first=0;first<count;) {
                int end=boundary(lines,first,60000);
                pages.add(new Page(out.size(),lines.get(first).start,first,end));
                for (int index=first;index<end;index++) {
                    Cue cue=lines.get(index);
                    if (cue.text.length()>CHARS) throw new IOException("Oversized subtitle cue");
                    byte[] text=cue.text.getBytes("UTF-8");
                    out.writeLong(cue.start);
                    out.writeLong(cue.end);
                    out.writeInt(text.length);
                    out.write(text);
                }
                first=end;
            }
        } catch (IOException failure) {
            file.delete();
            throw failure;
        }
        int length=0;
        while (prefix<count && length<3000) {
            String text=lines.get(prefix++).text.replaceAll("[\\u200b-\\u200d\\ufeff]","").trim().replaceAll("\\s+"," ");
            if (!text.isEmpty()) length+=text.length()+(length==0 ? 0 : 1);
        }
        identity=TranslationRules.identity(TranslationRules.transcript(lines.subList(0,prefix)));
    }

    int page(long time) {
        int low=0,high=pages.size();
        while (low<high) {
            int mid=(low+high)>>>1;
            if (pages.get(mid).time<=time) low=mid+1;
            else high=mid;
        }
        return Math.max(0,low-1);
    }

    int first(int page) { return page>=pages.size() ? count : pages.get(Math.max(0,page)).first; }
    @Override public int size() { return count; }

    @Override public synchronized Cue get(int index) {
        if (index<0 || index>=count) throw new IndexOutOfBoundsException();
        if (released) return new Cue(0,0,"");
        if (cached<0 || index<pages.get(cached).first || index>=pages.get(cached).end) {
            int low=0,high=pages.size();
            while (low<high) {
                int mid=(low+high)>>>1;
                if (pages.get(mid).end<=index) low=mid+1;
                else high=mid;
            }
            Page page=pages.get(low);
            List<Cue> loaded=new ArrayList<>(page.end-page.first);
            try (RandomAccessFile input=new RandomAccessFile(file,"r")) {
                input.seek(page.offset);
                byte[] bytes=new byte[(int)((low+1<pages.size() ? pages.get(low+1).offset : input.length())-page.offset)];
                input.readFully(bytes);
                DataInputStream rows=new DataInputStream(new ByteArrayInputStream(bytes));
                for (int row=page.first;row<page.end;row++) {
                    long start=rows.readLong(),end=rows.readLong();
                    int size=rows.readInt();
                    if (size<0 || size>rows.available()) throw new IOException();
                    loaded.add(new Cue(start,end,new String(bytes,bytes.length-rows.available(),size,"UTF-8")));
                    rows.skipBytes(size);
                }
            } catch (IOException failure) {
                if (released) return new Cue(0,0,"");
                throw new IllegalStateException("Cannot read subtitle page",failure);
            }
            cached=low;
            buffer=loaded;
        }
        return buffer.get(index-pages.get(cached).first);
    }

    List<Cue> window(int start,int end,List<Cue> previous,int offset) {
        List<Cue> result=new ArrayList<>(end-start);
        for (int index=start;index<end;index++) {
            int old=index-offset;
            if (old>=0 && old<previous.size()) result.add(previous.get(old));
            else {
                Cue cue=get(index);
                result.add(new Cue(cue.start,cue.end,cue.text));
            }
        }
        return result;
    }

    List<Cue> transcript(int first,int end,List<Cue> active) {
        return new AbstractList<Cue>() {
            public int size() { return count-(end-first)+active.size(); }
            public Cue get(int index) {
                if (index<first) return CueStore.this.get(index);
                if (index<first+active.size()) return active.get(index-first);
                return CueStore.this.get(index-first-active.size()+end);
            }
        };
    }
}
