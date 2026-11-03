package io.fastpix.data.domain.tracking

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CmcdParserTest {

    @Test
    fun `header values joined with commas parse into all fields`() {
        val payload = listOf(
            "br=3200,d=4004,ot=v,tb=6000",
            "bl=21300,dl=18500,mtp=48100,nor=\"../300kbps/segment35.m4v\",nrr=\"12323-48763\",su",
            "cid=\"faec5fc2-ac30-11ea-bb37-0242ac130002\",pr=1.08,sf=h,sid=\"6e2fb550-c457-11e9-bb97-0800200c9a66\",st=v,v=1",
            "bs,rtp=15000",
        ).joinToString(",")

        val f = CmcdParser.parse(payload)

        assertEquals(18, f.size)
        assertEquals(JsonPrimitive(3200L), f["rqmcbi"])
        assertEquals(JsonPrimitive(6000L), f["rqmcmabi"])
        assertEquals(JsonPrimitive(21300L), f["rqmcbflg"])
        assertEquals(JsonPrimitive(true), f["rqmcbftr"])
        assertEquals(JsonPrimitive(48100L), f["rqmcth"])
        assertEquals(JsonPrimitive(15000L), f["rqmcrdth"])
        assertEquals(JsonPrimitive(18500L), f["rqmcdd"])
        assertEquals(JsonPrimitive("v"), f["rqmcobty"])
        assertEquals(JsonPrimitive(4004L), f["rqmcobdu"])
        assertEquals(JsonPrimitive("../300kbps/segment35.m4v"), f["rqmcnxob"])
        assertEquals(JsonPrimitive("12323-48763"), f["rqmcnxrg"])
        assertEquals(JsonPrimitive("faec5fc2-ac30-11ea-bb37-0242ac130002"), f["rqmcctid"])
        assertEquals(JsonPrimitive("6e2fb550-c457-11e9-bb97-0800200c9a66"), f["rqmcsnid"])
        assertEquals(JsonPrimitive("h"), f["rqmcsmfm"])
        assertEquals(JsonPrimitive("v"), f["rqmcsmty"])
        assertEquals(JsonPrimitive(true), f["rqmcsp"])
        assertEquals(JsonPrimitive(1.08), f["rqmcpbre"])
        assertEquals(JsonPrimitive(1L), f["rqmcvn"])
    }

    @Test
    fun `commas inside quoted strings do not split`() {
        val f = CmcdParser.parse("cid=\"a,b\",br=100")
        assertEquals(JsonPrimitive("a,b"), f["rqmcctid"])
        assertEquals(JsonPrimitive(100L), f["rqmcbi"])
    }

    @Test
    fun `escaped quotes are unescaped`() {
        assertEquals(JsonPrimitive("say \"hi\""), CmcdParser.parse("cid=\"say \\\"hi\\\"\"")["rqmcctid"])
    }

    @Test
    fun `malformed and unknown entries are dropped, the rest kept`() {
        val f = CmcdParser.parse("br=abc,xyz=1,com.example-key=2,cid=unquoted,bl=500")
        assertEquals(setOf("rqmcbflg"), f.keys)
    }

    @Test
    fun `missing version is omitted, not defaulted`() {
        assertFalse(CmcdParser.parse("br=100").containsKey("rqmcvn"))
    }

    @Test
    fun `empty payload yields nothing`() {
        assertTrue(CmcdParser.parse(null).isEmpty())
        assertTrue(CmcdParser.parse("  ").isEmpty())
    }

    @Test
    fun `next object is sent URL-decoded, keeping literal plus signs`() {
        val f = CmcdParser.parse("nor=\"..%2F..%2Fab%2Bcd%3D%2Fvideo_1080%2F38.m4s\"")
        assertEquals(JsonPrimitive("../../ab+cd=/video_1080/38.m4s"), f["rqmcnxob"])
    }
}
