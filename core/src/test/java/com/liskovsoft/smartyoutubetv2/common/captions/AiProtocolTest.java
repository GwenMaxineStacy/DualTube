package com.liskovsoft.smartyoutubetv2.common.captions;

import org.json.JSONObject;
import org.junit.Test;
import okhttp3.Request;
import static org.junit.Assert.*;

public class AiProtocolTest {
    @Test public void protocols() throws Exception {
        String[] paths={"chat/completions","responses","messages","models/test:streamGenerateContent?alt=sse"};
        String[] auth={"Authorization","Authorization","x-api-key","x-goog-api-key"};
        String[] replies={
                "{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}",
                "{\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"ok\"}]}]}",
                "{\"content\":[{\"type\":\"text\",\"text\":\"ok\"}]}",
                "{\"candidates\":[{\"content\":{\"parts\":[{\"thought\":true,\"text\":\"hidden\"},{\"text\":\"ok\"}]}}]}"};
        String[] events={"{\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}",
                "{\"type\":\"response.output_text.delta\",\"delta\":\"ok\"}",
                "{\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"ok\"}}",replies[3]};
        String[] ends={"[DONE]","{\"type\":\"response.completed\"}","{\"type\":\"message_stop\"}",
                "{\"candidates\":[{\"finishReason\":\"STOP\"}]}"};
        for (AiProtocol protocol:AiProtocol.values()) {
            int index=protocol.ordinal();
            Request request=protocol.request("https://example.org/v1","test","sample","{\"X-Test\":\"1\"}","prompt","data",true);
            assertEquals("https://example.org/v1/"+paths[index],request.url().toString());
            assertEquals(index<2 ? "Bearer sample" : "sample",request.header(auth[index]));
            assertEquals("1",request.header("X-Test"));
            assertEquals("ok",protocol.read(new JSONObject(replies[index]),false));
            AiProtocol.Stream stream=new AiProtocol.Stream(protocol);
            assertEquals("ok",stream.accept(events[index]));
            assertFalse(stream.done);
            stream.accept(ends[index]);
            assertTrue(stream.done);
        }
    }

    @Test public void rejectUnsafeOverrides() throws Exception {
        String config="{\"base\":\"https://example.org/v1\",\"model\":\"test\",\"key\":\"sample\",";
        for (String extra:new String[]{"\"protocol\":\"bad\"","\"timeout\":181","\"headers\":{\"Host\":\"wrong\"}",
                "\"headers\":{\"X-Test\":\"bad\\nvalue\"}"}) {
            try {
                AiConfigProvider.parse(config+extra+"}");
                fail("Unsafe configuration");
            } catch (Exception expected) {
                assertNotNull(expected);
            }
        }
    }
}
