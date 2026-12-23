package usace.cc.plugin.api.cloud.aws;

import java.net.SocketTimeoutException;
import java.nio.file.NoSuchFileException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import software.amazon.awssdk.core.exception.ApiCallAttemptTimeoutException;
import software.amazon.awssdk.core.exception.ApiCallTimeoutException;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;

/** Describes an S3 failure without deciding whether the host should retry or exit. */
public enum S3FailureKind {
    CONFIGURATION, MISSING_INPUT, TRANSIENT, OTHER;

    /** Inspect typed causes and service status codes, including through SDK and manager wrappers. */
    public static S3FailureKind classify(Throwable failure) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = failure; cause != null && seen.add(cause); cause = cause.getCause()) {
            if (cause instanceof S3Connection.ConfigurationException || cause instanceof NoSuchBucketException) {
                return CONFIGURATION;
            }
            if (cause instanceof NoSuchFileException || cause instanceof NoSuchKeyException) {
                return MISSING_INPUT;
            }
            if (cause instanceof SocketTimeoutException || cause instanceof ApiCallTimeoutException
                    || cause instanceof ApiCallAttemptTimeoutException) {
                return TRANSIENT;
            }
            if (cause instanceof S3Exception service) {
                // Compatible services can return a generic S3Exception with a structured error code.
                var details = service.awsErrorDetails();
                String code = details == null ? null : details.errorCode();
                if ("NoSuchBucket".equals(code) || "InvalidAccessKeyId".equals(code)
                        || "InvalidBucketName".equals(code)) {
                    return CONFIGURATION;
                }
                if ("NoSuchKey".equals(code)) {
                    return MISSING_INPUT;
                }
                if ("RequestTimeout".equals(code) || "SlowDown".equals(code)) {
                    return TRANSIENT;
                }
                int status = service.statusCode();
                if (service.isThrottlingException() || status == 408 || status == 429
                        || status == 500 || status == 502 || status == 503 || status == 504) {
                    return TRANSIENT;
                }
            }
        }
        return OTHER;
    }
}
