package com.liskovsoft.smartyoutubetv2.common.captions;

import com.liskovsoft.smartyoutubetv2.common.captions.Timeline.Cue;
import java.util.*;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class CueStoreTest {
    @Rule public TemporaryFolder folder=new TemporaryFolder();

    private static List<Cue> track(int count,int duration) {
        return new AbstractList<Cue>() {
            public int size() { return count; }
            public Cue get(int index) {
                return new Cue((long)index*duration,(index+1L)*duration,"  原文\u200b  test 🎥 "+index);
            }
        };
    }

    @Test public void largeTrackRandomSeeksAndEviction() throws Exception {
        List<Cue> original=track(100000,100);
        CueStore store=new CueStore(folder.getRoot(),original);
        List<Cue> active=Collections.emptyList();
        int offset=0;
        Random random=new Random(17);
        for (int step=0; step<120; step++) {
            int index=step==0 ? 99999 : random.nextInt(original.size());
            long time=original.get(index).start;
            int page=store.page(time);
            int first=store.first(page-1),end=store.first(page+CueStore.WINDOW-1);
            active=store.window(first,end,active,offset);
            offset=first;
            assertTrue(active.size()<=CueStore.ROWS*CueStore.WINDOW);
            assertEquals(index-first,Timeline.at(active,time));
            assertEquals(original.get(index).text,active.get(index-first).text);
            int chars=0;
            for (Cue cue:active) chars+=cue.text.length();
            assertTrue(chars<=CueStore.WINDOW*CueStore.CHARS);
        }
        CueStore.release(store);
        assertEquals(0,folder.getRoot().list().length);
    }

    @Test public void overlapAndTranscript() throws Exception {
        List<Cue> original=track(900,1000);
        CueStore store=new CueStore(folder.getRoot(),original);
        assertEquals(TranslationRules.identity(TranslationRules.transcript(original)),store.identity);
        assertEquals(TranslationRules.transcript(original),TranslationRules.transcript(store));
        List<Cue> first=store.window(0,300,Collections.emptyList(),0);
        first.get(101).translated="译文";
        List<Cue> next=store.window(60,420,first,0);
        assertSame(first.get(101),next.get(41));
        assertNull(store.get(101).translated);
        next.remove(0);
        List<Cue> transcript=store.transcript(60,420,next);
        assertEquals(899,transcript.size());
        assertEquals("译文",transcript.get(100).translated);
        assertEquals(original.get(59).text,transcript.get(59).text);
        assertEquals(original.get(420).text,transcript.get(419).text);
        assertEquals(original.get(899).text,transcript.get(898).text);
    }

    @Test public void pageBoundariesAndExport() throws Exception {
        List<Cue> original=track(385,1700);
        CueStore store=new CueStore(folder.getRoot(),original);
        for (int mode=0; mode<=2; mode++) {
            List<Cue> all=new ArrayList<>();
            StringBuilder srt=new StringBuilder();
            int number=0;
            for (int start=0;start<store.size();) {
                int end=CaptionExport.boundary(store,start,60000);
                assertEquals(store.first(store.page(store.get(start).start)+1),end);
                List<Cue> chunk=store.window(start,end,Collections.emptyList(),0);
                for (Cue cue:chunk) cue.translated="译文 "+cue.start;
                all.addAll(chunk);
                number=CaptionExport.writeRows(srt,chunk,mode,false,number);
                start=end;
            }
            assertEquals(original.size(),number);
            assertEquals(CaptionExport.srt(all,mode,false),srt.toString());
        }
    }

    @Test public void denseTrackSplitsBeforeCharacterLimit() throws Exception {
        String text=String.join("",Collections.nCopies(17000,"长"));
        List<Cue> dense=Arrays.asList(new Cue(0,100,text),new Cue(100,200,text));
        CueStore store=new CueStore(folder.getRoot(),dense);
        assertEquals(1,store.page(100));
        assertEquals(1,Timeline.nextChunk(dense,Collections.emptySet(),0,1).size());
    }
}
