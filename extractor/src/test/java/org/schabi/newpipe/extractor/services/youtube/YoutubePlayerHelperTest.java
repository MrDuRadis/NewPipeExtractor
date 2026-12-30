package org.schabi.newpipe.extractor.services.youtube;

import org.junit.jupiter.api.Test;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.utils.JavaScript;

import static org.junit.jupiter.api.Assertions.assertEquals;

class YoutubePlayerHelperTest {
    @Test
    void generatedHelperInvokesNamedFunctionRatherThanAssigningItsBody()
            throws ParsingException {
        // Entirely synthetic player with a minimal URL-like object; no downloader is needed.
        final String player = """
                var QO=function(a,b,c){var F=new Request();F.set("alr","yes");c&&F.set("unused","yes");return F;};
                function Request(){ this.data={}; }
                Request.prototype.transform=function(){ this.set("n","processed-"+this.get("n")); };
                Request.prototype.set=function(k,v){ this.data[k]=v; };
                Request.prototype.get=function(k){ return this.data[k]; };
                """;
        final String helper = YoutubeThrottlingParameterUtils.getDeobfuscationCode(player);
        assertEquals("processed-sample", JavaScript.run(helper,
                YoutubeThrottlingParameterUtils.DEOBFUSCATION_FUNCTION_NAME, "sample"));
    }
}
