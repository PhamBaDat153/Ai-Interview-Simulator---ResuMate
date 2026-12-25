package resumate.source.Service.ml;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.time.Clock;
import java.time.Duration;

/**
 * MlClient nối vào máy chủ giả để test không cần dịch vụ ML thật.
 */
public final class MlTestSupport {

    public static final ObjectMapper MAPPER = new ObjectMapper()
            .findAndRegisterModules()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    public final MockRestServiceServer server;
    public final MlClient client;

    private MlTestSupport(MockRestServiceServer server, MlClient client) {
        this.server = server;
        this.client = client;
    }

    public static MlTestSupport create() {
        return create(Clock.systemUTC());
    }

    public static MlTestSupport create(Clock clock) {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://ml.test");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        MlClient.Channel channel = new MlClient.Channel(builder.build(),
                new CircuitBreaker(3, Duration.ofSeconds(30), clock));
        return new MlTestSupport(server, new MlClient(MAPPER, channel, channel));
    }
}
