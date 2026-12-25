package resumate.source.Configuration;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class ContentPolicyTest {

    private static final Path RESOURCES = Path.of("src/main/resources");
    // Thuộc tính on…="" hoặc thẻ script không trỏ tới file. Khối ld+json chỉ là dữ liệu, trình duyệt không chạy.
    private static final Pattern INLINE_CODE = Pattern.compile("\\son[a-z]+\\s*=|<script(?![^>]*(?:\\bsrc=|application/ld\\+json))|javascript:");

    @Test
    void pagesContainNoInlineCodeBecauseTheBrowserWouldRefuseToRunIt() throws IOException {
        try (Stream<Path> files = Files.walk(RESOURCES.resolve("templates"))) {
            for (Path file : files.filter(path -> path.toString().endsWith(".html")).toList()) {
                Matcher found = INLINE_CODE.matcher(Files.readString(file));
                assertThat(found.find()).as("mã viết thẳng trong " + file).isFalse();
            }
        }
    }

    @Test
    void theVoiceRoomMayLoadExactlyTheSdkVersionItAsksFor() throws IOException {
        Matcher sdk = Pattern.compile("GENAI_SDK_URL = '([^']+/)\\+esm'")
                .matcher(Files.readString(RESOURCES.resolve("static/js/live-voice.js")));

        assertThat(sdk.find()).isTrue();
        assertThat(ContentPolicy.VOICE_ROOM).contains(" " + sdk.group(1) + " ");
        assertThat(ContentPolicy.PAGES).doesNotContain("jsdelivr", "generativelanguage", "unsafe-eval")
                .contains("script-src 'self';");
    }
}
