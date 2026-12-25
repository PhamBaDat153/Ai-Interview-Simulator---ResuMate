package resumate.source;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import resumate.source.DTO.EvaluationResponse;
import resumate.source.Service.EvaluateService;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

/**
 * Một người không được tiêu hết hạn mức AI của cả trang web.
 */
@SpringBootTest(properties = "resumate.limits.ai-guest=2")
@AutoConfigureMockMvc
class UsageLimitsTest {

    @Autowired
    private MockMvc mockMvc;
    @MockitoBean
    private EvaluateService evaluateService;

    private static RequestPostProcessor from(String address) {
        return request -> {
            request.setRemoteAddr(address);
            return request;
        };
    }

    @Test
    void guestsShareTheirNetworksLimitAndKeepWhatTheyTyped() throws Exception {
        when(evaluateService.evaluate(any())).thenReturn(new EvaluationResponse());

        for (String address : new String[]{"2001:db8::1", "2001:db8::2"}) {
            mockMvc.perform(post("/cv-evaluation").param("cvText", "CV").param("jdText", "JD").with(csrf()).with(from(address)))
                    .andExpect(view().name("evaluationResult"));
        }

        mockMvc.perform(post("/cv-evaluation").param("cvText", "CV của An").param("jdText", "JD").with(csrf()).with(from("2001:db8::3")))
                .andExpect(view().name("cvEvaluation"))
                .andExpect(content().string(containsString("Bạn đã dùng hết 2 lượt AI trong một giờ")))
                .andExpect(content().string(containsString("Đăng nhập để có lượt riêng")))
                .andExpect(content().string(containsString("CV của An")));
        verify(evaluateService, times(2)).evaluate(any());

        mockMvc.perform(post("/cv-evaluation").param("cvText", "CV").param("jdText", "JD").with(csrf()).with(from("10.0.0.9")))
                .andExpect(view().name("evaluationResult"));
    }
}
