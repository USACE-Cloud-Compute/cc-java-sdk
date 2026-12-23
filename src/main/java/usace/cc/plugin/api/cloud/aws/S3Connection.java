package usace.cc.plugin.api.cloud.aws;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Map;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import usace.cc.plugin.api.EnvironmentVariables;

final class S3Connection {
    static final class ConfigurationException extends IllegalArgumentException {
        ConfigurationException(String setting) {
            super("Missing or invalid S3 setting: " + setting);
        }
    }

    private S3Connection() {}

    static AWSConfig settings(String profile, Map<String, String> env) {
        if (profile == null || profile.isBlank()) {
            throw new ConfigurationException("profile");
        }
        String prefix = profile + "_";
        AWSConfig config = new AWSConfig();
        config.aws_region = required(env, prefix, EnvironmentVariables.AWS_DEFAULT_REGION);
        config.aws_bucket = required(env, prefix, EnvironmentVariables.AWS_S3_BUCKET);
        config.aws_access_key_id = required(env, prefix, EnvironmentVariables.AWS_ACCESS_KEY_ID);
        config.aws_secret_access_key_id = required(env, prefix, EnvironmentVariables.AWS_SECRET_ACCESS_KEY);
        config.aws_endpoint = env.get(prefix + EnvironmentVariables.AWS_ENDPOINT);
        return config;
    }

    private static String required(Map<String, String> env, String prefix, String setting) {
        String value = env.get(prefix + setting);
        if (value == null || value.isBlank()) {
            throw new ConfigurationException(setting);
        }
        return value;
    }

    static S3Client open(AWSConfig config) {
        var credentials = AwsBasicCredentials.create(config.aws_access_key_id, config.aws_secret_access_key_id);
        var builder = S3Client.builder()
                .region(Region.of(config.aws_region))
                .credentialsProvider(StaticCredentialsProvider.create(credentials));
        if (config.aws_endpoint != null && !config.aws_endpoint.isEmpty()) {
            builder.endpointOverride(endpoint(config.aws_endpoint)).forcePathStyle(true);
        }
        return builder.build();
    }

    private static URI endpoint(String value) {
        try {
            URI uri = new URI(value);
            if (("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getRawUserInfo() == null
                    && uri.getRawQuery() == null && uri.getRawFragment() == null
                    && uri.getPort() != 0 && uri.getPort() <= 65535) {
                return uri;
            }
        } catch (URISyntaxException e) {
            // The parser exception contains the raw endpoint, which may include credentials.
            throw new ConfigurationException(EnvironmentVariables.AWS_ENDPOINT);
        }
        throw new ConfigurationException(EnvironmentVariables.AWS_ENDPOINT);
    }
}
