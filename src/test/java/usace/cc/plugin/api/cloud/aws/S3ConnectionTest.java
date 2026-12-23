package usace.cc.plugin.api.cloud.aws;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.awscore.exception.AwsErrorDetails;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;
import usace.cc.plugin.api.ConnectionDataStore.FailedToConnectError;
import usace.cc.plugin.api.DataStore;
import usace.cc.plugin.api.DataStore.DataStoreException;

class S3ConnectionTest {
    private final Map<String, String> settings = Map.of(
            "WORK_AWS_DEFAULT_REGION", "us-east-1",
            "WORK_AWS_S3_BUCKET", "bucket",
            "WORK_AWS_ACCESS_KEY_ID", "example",
            "WORK_AWS_SECRET_ACCESS_KEY", "example-secret");

    @Test
    void requiresProfileAndNonblankSettings() {
        assertThrows(S3Connection.ConfigurationException.class, () -> S3Connection.settings(null, settings));
        for (String key : settings.keySet()) {
            var env = new HashMap<>(settings);
            env.put(key, "  ");
            var error = assertThrows(S3Connection.ConfigurationException.class,
                    () -> S3Connection.settings("WORK", env));
            assertTrue(error.getMessage().contains(key.substring("WORK_".length())));
            assertEquals(S3FailureKind.CONFIGURATION, S3FailureKind.classify(error));
        }
    }

    @Test
    void missingAndNonStringRootsFailBeforeOpeningClient() throws Exception {
        for (String json : new String[] {"{}", "{\"params\":{\"root\":42}}"}) {
            DataStore ds = new ObjectMapper().readValue(json, DataStore.class);
            var store = new FileStoreS3();
            var error = assertThrows(FailedToConnectError.class, () -> store.connect(ds));
            assertTrue(error.getMessage().contains("params.root"));
            assertEquals(S3FailureKind.CONFIGURATION, S3FailureKind.classify(error));
            assertNull(store.rawSession());
        }
    }

    @Test
    void acceptsDefaultAndCustomEndpointsWithoutSendingRequests() {
        var config = S3Connection.settings("WORK", settings);
        try (var client = S3Connection.open(config)) {
            assertEquals("us-east-1", client.serviceClientConfiguration().region().id());
        }
        config.aws_endpoint = "http://localhost:9000";
        try (var client = S3Connection.open(config)) {
            assertEquals(config.aws_endpoint, client.serviceClientConfiguration().endpointOverride().orElseThrow().toString());
        }
    }

    @Test
    void rejectsUnsafeOrInvalidEndpointsWithoutEchoingValues() {
        var config = S3Connection.settings("WORK", settings);
        for (String endpoint : new String[] {"private-host", "ftp://private-host",
                "https://private-user@host", "https://host/?private-signature", "http://private-host:65536"}) {
            config.aws_endpoint = endpoint;
            var error = assertThrows(S3Connection.ConfigurationException.class, () -> S3Connection.open(config));
            assertFalse(error.toString().contains("private"));
        }
    }

    @Test
    void usesStructuredCodesForUnmodeledServiceErrors() {
        Map.of("NoSuchBucket", S3FailureKind.CONFIGURATION,
                "InvalidAccessKeyId", S3FailureKind.CONFIGURATION,
                "NoSuchKey", S3FailureKind.MISSING_INPUT,
                "SlowDown", S3FailureKind.TRANSIENT,
                "RequestTimeout", S3FailureKind.TRANSIENT,
                "AccessDenied", S3FailureKind.OTHER).forEach((code, kind) -> {
            var details = AwsErrorDetails.builder().errorCode(code).build();
            var failure = S3Exception.builder().awsErrorDetails(details).build();
            assertEquals(kind, S3FailureKind.classify(failure), code);
        });
    }

    @Test
    void distinguishesServiceErrorsWithoutReadingMessages() {
        assertEquals(S3FailureKind.CONFIGURATION, S3FailureKind.classify(
                new DataStoreException(NoSuchBucketException.builder().build())));
        assertEquals(S3FailureKind.MISSING_INPUT, S3FailureKind.classify(
                new DataStoreException(NoSuchKeyException.builder().build())));
        for (int status : new int[] {408, 429, 500, 502, 503, 504}) {
            assertEquals(S3FailureKind.TRANSIENT, S3FailureKind.classify(
                    S3Exception.builder().statusCode(status).build()));
        }
        assertEquals(S3FailureKind.OTHER, S3FailureKind.classify(
                S3Exception.builder().statusCode(403).message("timeout NoSuchKey").build()));
    }
}
