package io.agora.rtc.example.basic;

import io.agora.rtc.AgoraRtcConn;
import io.agora.rtc.AgoraService;
import io.agora.rtc.AgoraServiceConfig;
import io.agora.rtc.Constants;
import io.agora.rtc.IRtcConnObserver;
import io.agora.rtc.LocalAccessPointConfiguration;
import io.agora.rtc.RtcConnConfig;
import io.agora.rtc.RtcConnInfo;
import io.agora.rtc.RtcConnPublishConfig;
import io.agora.rtc.example.common.SampleLogger;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Joins a channel using a service-level local access point. */
public class LocalAccessPointTest {
    private static final String DEFAULT_LOG_PATH = "logs/agora_logs/local-access-point.log";
    private static final int JOIN_TIMEOUT_SECONDS = 20;
    private String appId = "";
    private String token = "";
    private String channelId = "java-local-ap-test";
    private String userId = "0";
    private String[] localAccessPointIps = {};
    private String verifyDomainName = "";
    private Constants.LocalProxyMode mode = Constants.LocalProxyMode.LocalOnly;
    private boolean disableAut = false;

    private AgoraService service;
    private AgoraRtcConn conn;
    private boolean forceExit = true;

    public void setForceExit(boolean forceExit) {
        this.forceExit = forceExit;
    }

    public void start() throws IOException, InterruptedException {
        if (appId.isEmpty() || channelId.isEmpty() || localAccessPointIps.length == 0 || verifyDomainName.isEmpty()) {
            throw new IllegalArgumentException("Fill in appId, channelId, localAccessPointIps and verifyDomainName");
        }
        Path logPath = Paths.get(DEFAULT_LOG_PATH).toAbsolutePath();
        Files.createDirectories(logPath.getParent());

        LocalAccessPointConfiguration local = new LocalAccessPointConfiguration();
        local.setIpList(localAccessPointIps);
        local.setVerifyDomainName(verifyDomainName);
        local.setMode(mode);
        local.setDisableAut(disableAut);

        service = new AgoraService();
        try {
            AgoraServiceConfig serviceConfig = new AgoraServiceConfig();
            serviceConfig.setAppId(appId);
            serviceConfig.setEnableAudioDevice(0);
            serviceConfig.setUseStringUid(0);
            serviceConfig.setLogFilePath(logPath.toString());
            serviceConfig.setLogFilters(Constants.LOG_FILTER_DEBUG);
            check("initialize", service.initialize(serviceConfig));
            check("setGlobalLocalAccessPoint", service.setGlobalLocalAccessPoint(local));
            SampleLogger.log("Service-level local access point configured, RTC log: " + logPath);
            startConnection();
        } finally {
            try {
                releaseConn();
            } finally {
                releaseAgoraService();
            }
        }
        if (forceExit) {
            System.exit(0);
        }
    }

    private void startConnection() throws InterruptedException {
        RtcConnConfig config = new RtcConnConfig();
        config.setClientRoleType(Constants.CLIENT_ROLE_BROADCASTER);
        config.setChannelProfile(Constants.CHANNEL_PROFILE_LIVE_BROADCASTING);
        config.setAutoSubscribeAudio(0);
        config.setAutoSubscribeVideo(0);
        RtcConnPublishConfig publish = new RtcConnPublishConfig();
        publish.setIsPublishAudio(false);
        publish.setIsPublishVideo(false);
        publish.setAudioPublishType(Constants.AudioPublishType.NO_PUBLISH);
        publish.setVideoPublishType(Constants.VideoPublishType.NO_PUBLISH);
        conn = service.agoraRtcConnCreate(config, publish);
        if (conn == null) {
            throw new IllegalStateException("Unable to create RTC connection");
        }
        CountDownLatch taskFinishLatch = new CountDownLatch(1);
        AtomicInteger connectionResult = new AtomicInteger(Integer.MIN_VALUE);
        check("registerObserver", conn.registerObserver(new IRtcConnObserver() {
            @Override
            public void onConnected(AgoraRtcConn connection, RtcConnInfo info, int reason) {
                SampleLogger.log("onConnected channelId:" + info.getChannelId()
                        + " userId:" + info.getLocalUserId() + " reason:" + reason);
                if (connectionResult.compareAndSet(Integer.MIN_VALUE, 0)) {
                    taskFinishLatch.countDown();
                }
            }

            @Override
            public void onConnectionFailure(AgoraRtcConn connection, RtcConnInfo info, int reason) {
                SampleLogger.error("onConnectionFailure reason:" + reason);
                if (connectionResult.compareAndSet(Integer.MIN_VALUE, reason == 0 ? -1 : reason)) {
                    taskFinishLatch.countDown();
                }
            }
        }));
        check("connect", conn.connect(token, channelId, userId));
        if (!taskFinishLatch.await(JOIN_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            throw new IllegalStateException("RTC connection timed out after " + JOIN_TIMEOUT_SECONDS + " seconds");
        }
        if (connectionResult.get() != 0) {
            throw new IllegalStateException("RTC connection failed with reason " + connectionResult.get());
        }
    }

    private void releaseConn() {
        if (conn != null) {
            try {
                int ret = conn.disconnect();
                SampleLogger.log("disconnect ret:" + ret);
            } finally {
                conn.destroy();
                conn = null;
            }
        }
    }

    private void releaseAgoraService() {
        if (service != null) {
            service.destroy();
            service = null;
        }
    }

    private static void check(String operation, int result) {
        if (result != 0) {
            throw new IllegalStateException(operation + " failed with SDK code " + result);
        }
    }
}
