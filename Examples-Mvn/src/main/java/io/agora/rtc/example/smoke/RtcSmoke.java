package io.agora.rtc.example.smoke;

import io.agora.media.RtcTokenBuilder2;
import io.agora.rtc.AgoraLocalUser;
import io.agora.rtc.AgoraRtcConn;
import io.agora.rtc.AgoraService;
import io.agora.rtc.AgoraServiceConfig;
import io.agora.rtc.AgoraVideoEncodedFrameObserver;
import io.agora.rtc.AgoraVideoFrameObserver2;
import io.agora.rtc.AudioFrame;
import io.agora.rtc.Constants;
import io.agora.rtc.EncodedVideoFrameInfo;
import io.agora.rtc.ExternalVideoFrame;
import io.agora.rtc.IAudioFrameObserver;
import io.agora.rtc.ILocalUserObserver;
import io.agora.rtc.IRtcConnObserver;
import io.agora.rtc.IVideoEncodedFrameObserver;
import io.agora.rtc.IVideoFrameObserver2;
import io.agora.rtc.RtcConnConfig;
import io.agora.rtc.RtcConnInfo;
import io.agora.rtc.RtcConnPublishConfig;
import io.agora.rtc.SDK;
import io.agora.rtc.VadProcessResult;
import io.agora.rtc.VideoDimensions;
import io.agora.rtc.VideoEncoderConfig;
import io.agora.rtc.VideoFrame;
import io.agora.rtc.VideoSubscriptionOptions;
import io.agora.rtc.example.mediautils.H264Manager;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class RtcSmoke {
    private static final int SENDER = 1001;
    private static final int RECEIVER = 1002;
    private static final int SAMPLE_RATE = 16000;
    private static final int YUV_WIDTH = 640;
    private static final int YUV_HEIGHT = 360;
    private static final int KEY_FRAME = Constants.VideoFrameType.VIDEO_FRAME_TYPE_KEY_FRAME.getValue();

    private enum Scenario { PCM, YUV, H264, DATASTREAM }

    private RtcSmoke() {
    }

    public static void main(String[] args) throws IOException {
        String result;
        try {
            String appId = System.getenv("AGORA_APP_ID");
            require(appId != null && appId.matches("[0-9a-fA-F]{32}"), "Missing or invalid AGORA_APP_ID");
            String certificate = System.getenv().getOrDefault("AGORA_APP_CERTIFICATE", "").trim();
            require(certificate.isEmpty() || certificate.matches("[0-9a-fA-F]{32}"),
                    "Invalid AGORA_APP_CERTIFICATE");
            run(Scenario.valueOf(args[0]), args[1], appId, certificate.equalsIgnoreCase(appId) ? "" : certificate);
            result = "PASS";
        } catch (SmokeFailure failure) {
            result = failure.getMessage();
        } catch (Exception | LinkageError failure) {
            result = "Unexpected " + failure.getClass().getSimpleName();
        }
        Files.write(Paths.get(args[2]), Arrays.asList(result), StandardCharsets.UTF_8);
        System.exit("PASS".equals(result) ? 0 : 1);
    }

    private static void run(Scenario scenario, String expectedVersion, String appId, String certificate)
            throws Exception {
        require(expectedVersion.equals(AgoraService.getSdkVersion()), "Unexpected SDK version");
        String channel = "java-ci-" + UUID.randomUUID();
        AgoraService service = new AgoraService();
        try {
            AgoraServiceConfig config = new AgoraServiceConfig();
            config.setAppId(appId);
            config.setEnableAudioDevice(0);
            config.setEnableAudioProcessor(1);
            config.setEnableVideo(1);
            config.setUseStringUid(0);
            config.setAudioScenario(Constants.AUDIO_SCENARIO_AI_SERVER);
            config.setLogFilters(Constants.LOG_FILTER_ERROR);
            config.setLogFilePath("/dev/null");
            check(service.initialize(config), "initialize");

            try (Peer sender = new Peer(service, SENDER, scenario);
                    Peer receiver = new Peer(service, RECEIVER, Scenario.DATASTREAM)) {
                receiver.connect(appId, certificate, channel);
                sender.connect(appId, certificate, channel);
                switch (scenario) {
                    case PCM:
                        testPcm(sender.connection, receiver.connection, channel);
                        break;
                    case YUV:
                        testYuv(sender.connection, receiver.connection, channel);
                        break;
                    case H264:
                        testH264(sender.connection, receiver.connection);
                        break;
                    case DATASTREAM:
                        testDataStream(sender.connection, receiver.connection, channel);
                        break;
                    default:
                        throw new AssertionError(scenario);
                }
            }
        } finally {
            service.destroy();
            SDK.unload();
        }
    }

    private static void testPcm(AgoraRtcConn sender, AgoraRtcConn receiver, String channel)
            throws Exception {
        AtomicInteger frames = new AtomicInteger();
        check(receiver.getLocalUser().setPlaybackAudioFrameBeforeMixingParameters(1, SAMPLE_RATE),
                "configure PCM observer");
        check(receiver.registerAudioFrameObserver(new IAudioFrameObserver() {
            @Override
            public int onPlaybackAudioFrameBeforeMixing(AgoraLocalUser user, String receivedChannel,
                    String uid, AudioFrame frame, VadProcessResult vad) {
                if (channel.equals(receivedChannel) && Integer.toString(SENDER).equals(uid) && frame != null
                        && frame.getSamplesPerSec() == SAMPLE_RATE && frame.getChannels() == 1
                        && frame.getBytesPerSample() == 2 && frame.getSamplesPerChannel() > 0
                        && frame.getBuffer() != null
                        && frame.getBuffer().remaining() >= frame.getSamplesPerChannel() * 2
                        && containsPcmSignal(frame.getBuffer(), frame.getSamplesPerChannel())) {
                    frames.incrementAndGet();
                }
                return 1;
            }
        }, false, null), "register PCM observer");
        check(receiver.getLocalUser().subscribeAudio(Integer.toString(SENDER)), "subscribe PCM");
        check(sender.publishAudio(), "publish PCM");
        byte[] audio = Files.readAllBytes(Paths.get("test_data/send_audio_16k_1ch.pcm"));
        int chunkBytes = SAMPLE_RATE / 100 * 2;
        int chunks = audio.length / chunkBytes;
        require(chunks > 0, "PCM fixture is empty");
        for (int i = 0; i < 1200 && frames.get() < 5; i++) {
            int offset = i % chunks * chunkBytes;
            check(sender.pushAudioPcmData(Arrays.copyOfRange(audio, offset, offset + chunkBytes),
                    SAMPLE_RATE, 1), "push PCM");
            Thread.sleep(10);
        }
        require(frames.get() >= 5, "PCM receive timeout: fewer than five valid non-silent frames");
    }

    private static boolean containsPcmSignal(ByteBuffer source, int samples) {
        ByteBuffer pcm = source.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < samples; i++) {
            if (Math.abs((int) pcm.getShort()) > 64) {
                return true;
            }
        }
        return false;
    }

    private static void testYuv(AgoraRtcConn sender, AgoraRtcConn receiver, String channel)
            throws Exception {
        AtomicInteger frames = new AtomicInteger();
        CountDownLatch changes = new CountDownLatch(1);
        AgoraVideoFrameObserver2 observer = new AgoraVideoFrameObserver2(new IVideoFrameObserver2() {
            private Integer firstLuma;

            @Override
            public synchronized void onFrame(AgoraVideoFrameObserver2 source, String receivedChannel,
                    String uid, VideoFrame frame) {
                if (!channel.equals(receivedChannel) || !Integer.toString(SENDER).equals(uid)
                        || frame == null || frame.getWidth() != YUV_WIDTH || frame.getHeight() != YUV_HEIGHT
                        || frame.getYBuffer() == null || !frame.getYBuffer().hasRemaining()
                        || frame.getUBuffer() == null || !frame.getUBuffer().hasRemaining()
                        || frame.getVBuffer() == null || !frame.getVBuffer().hasRemaining()) {
                    return;
                }
                ByteBuffer y = frame.getYBuffer().duplicate();
                int fingerprint = 1;
                while (y.hasRemaining()) {
                    fingerprint = 31 * fingerprint + y.get();
                }
                frames.incrementAndGet();
                if (firstLuma == null) {
                    firstLuma = fingerprint;
                } else if (firstLuma != fingerprint) {
                    changes.countDown();
                }
            }
        });
        // The connection retains and destroys the registered native observer.
        check(receiver.registerVideoFrameObserver(observer), "register YUV observer");
        subscribeVideo(receiver, false);
        VideoEncoderConfig config = new VideoEncoderConfig();
        config.setCodecType(Constants.VIDEO_CODEC_H264);
        config.setDimensions(new VideoDimensions(YUV_WIDTH, YUV_HEIGHT));
        config.setFrameRate(15);
        check(sender.setVideoEncoderConfig(config), "configure YUV encoder");
        check(sender.publishVideo(), "publish YUV");
        byte[] video = Files.readAllBytes(Paths.get("test_data/360p_I420.yuv"));
        int frameSize = YUV_WIDTH * YUV_HEIGHT * 3 / 2;
        int totalFrames = video.length / frameSize;
        require(totalFrames >= 2, "YUV fixture has too few frames");
        ByteBuffer buffer = ByteBuffer.allocateDirect(frameSize);
        ExternalVideoFrame frame = new ExternalVideoFrame();
        frame.setBuffer(buffer);
        frame.setHeight(YUV_HEIGHT);
        frame.setStride(YUV_WIDTH);
        frame.setFormat(Constants.EXTERNAL_VIDEO_FRAME_PIXEL_FORMAT_I420);
        frame.setType(Constants.EXTERNAL_VIDEO_FRAME_BUFFER_TYPE_RAW_DATA);
        for (int i = 0; i < 180 && (frames.get() < 3 || changes.getCount() != 0); i++) {
            buffer.clear();
            buffer.put(video, i % totalFrames * frameSize, frameSize);
            buffer.flip();
            frame.setTimestamp(System.currentTimeMillis());
            check(sender.pushVideoFrame(frame), "push YUV");
            Thread.sleep(67);
        }
        require(frames.get() >= 3 && changes.getCount() == 0, "YUV receive timeout: missing frame or luma change");
    }

    private static void testH264(AgoraRtcConn sender, AgoraRtcConn receiver) throws Exception {
        AtomicInteger keyFrames = new AtomicInteger();
        AtomicInteger followingFrames = new AtomicInteger();
        AgoraVideoEncodedFrameObserver observer =
                new AgoraVideoEncodedFrameObserver(new IVideoEncodedFrameObserver() {
                    @Override
                    public int onEncodedVideoFrame(AgoraVideoEncodedFrameObserver source, int uid,
                            ByteBuffer data, EncodedVideoFrameInfo info) {
                        if (uid == SENDER && data != null && data.hasRemaining() && info != null
                                && info.getCodecType() == Constants.VIDEO_CODEC_H264) {
                            if (info.getFrameType() == KEY_FRAME) {
                                keyFrames.incrementAndGet();
                            } else if (keyFrames.get() > 0) {
                                followingFrames.incrementAndGet();
                            }
                        }
                        return 1;
                    }
                });
        check(receiver.registerVideoEncodedFrameObserver(observer), "register H264 observer");
        subscribeVideo(receiver, true);
        check(sender.publishVideo(), "publish H264");
        H264Manager.load("test_data/send_video.h264");
        List<H264Manager.H264Frame> frames = H264Manager.getAllFrames();
        require(frames.stream().anyMatch(frame -> frame.frameType == KEY_FRAME), "H264 fixture has no key frame");
        EncodedVideoFrameInfo info = new EncodedVideoFrameInfo();
        info.setCodecType(Constants.VIDEO_CODEC_H264);
        info.setStreamType(Constants.VIDEO_STREAM_HIGH);
        info.setWidth(352);
        info.setHeight(288);
        info.setFramesPerSecond(25);
        for (int i = 0; i < 375 && followingFrames.get() < 3; i++) {
            H264Manager.H264Frame frame = frames.get(i % frames.size());
            info.setFrameType(frame.frameType);
            info.setCaptureTimeMs(System.currentTimeMillis());
            int result = sender.pushVideoEncodedData(frame.data, info);
            // The encoded sender exposes its native boolean result as an int.
            require(result == 1, "push H264 failed with SDK code " + result);
            Thread.sleep(40);
        }
        require(followingFrames.get() >= 3, "H264 receive timeout: missing key frame or subsequent frames");
    }

    private static void subscribeVideo(AgoraRtcConn receiver, boolean encoded) {
        VideoSubscriptionOptions options = new VideoSubscriptionOptions();
        options.setType(Constants.VIDEO_STREAM_HIGH);
        options.setEncodedFrameOnly(encoded ? 1 : 0);
        check(receiver.getLocalUser().subscribeVideo(Integer.toString(SENDER), options), "subscribe video");
    }

    private static void testDataStream(AgoraRtcConn sender, AgoraRtcConn receiver, String channel)
            throws Exception {
        byte[] outgoing = (channel + "-sender-1").getBytes(StandardCharsets.UTF_8);
        byte[] reply = (channel + "-receiver-1").getBytes(StandardCharsets.UTF_8);
        CountDownLatch senderReceived = expectMessage(sender, RECEIVER, reply);
        CountDownLatch receiverReceived = expectMessage(receiver, SENDER, outgoing);
        for (int i = 0; i < 20 && (receiverReceived.getCount() != 0 || senderReceived.getCount() != 0); i++) {
            if (receiverReceived.getCount() != 0) {
                check(sender.sendStreamMessage(outgoing), "send DataStream request");
            }
            if (senderReceived.getCount() != 0) {
                check(receiver.sendStreamMessage(reply), "send DataStream reply");
            }
            Thread.sleep(500);
        }
        require(receiverReceived.getCount() == 0 && senderReceived.getCount() == 0,
                "DataStream receive timeout: payload or sender UID did not match");
    }

    private static CountDownLatch expectMessage(AgoraRtcConn connection, int peer, byte[] expected) {
        CountDownLatch received = new CountDownLatch(1);
        check(connection.registerLocalUserObserver(new ILocalUserObserver() {
            @Override
            public void onStreamMessage(AgoraLocalUser user, String uid, int streamId, byte[] payload) {
                if (Integer.toString(peer).equals(uid) && Arrays.equals(expected, payload)) {
                    received.countDown();
                }
            }
        }), "register DataStream observer");
        return received;
    }

    private static void check(int result, String operation) {
        require(result == 0, operation + " failed with SDK code " + result);
    }

    private static void require(boolean condition, String failure) {
        if (!condition) {
            throw new SmokeFailure(failure);
        }
    }

    private static final class SmokeFailure extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private SmokeFailure(String message) {
            super(message);
        }
    }

    private static final class Peer implements AutoCloseable {
        private final AgoraRtcConn connection;
        private final int uid;

        private Peer(AgoraService service, int uid, Scenario scenario) {
            this.uid = uid;
            RtcConnConfig config = new RtcConnConfig();
            config.setClientRoleType(Constants.CLIENT_ROLE_BROADCASTER);
            config.setChannelProfile(Constants.CHANNEL_PROFILE_LIVE_BROADCASTING);
            config.setAutoSubscribeAudio(0);
            config.setAutoSubscribeVideo(0);

            RtcConnPublishConfig publish = new RtcConnPublishConfig();
            publish.setAudioScenario(Constants.AUDIO_SCENARIO_AI_SERVER);
            publish.setAudioProfile(Constants.AUDIO_PROFILE_DEFAULT);
            publish.setIsPublishAudio(scenario == Scenario.PCM);
            publish.setIsPublishVideo(scenario == Scenario.YUV || scenario == Scenario.H264);
            publish.setAudioPublishType(scenario == Scenario.PCM
                    ? Constants.AudioPublishType.PCM : Constants.AudioPublishType.NO_PUBLISH);
            publish.setVideoPublishType(scenario == Scenario.H264 ? Constants.VideoPublishType.ENCODED_IMAGE
                    : scenario == Scenario.YUV ? Constants.VideoPublishType.YUV : Constants.VideoPublishType.NO_PUBLISH);
            connection = service.agoraRtcConnCreate(config, publish);
            require(connection != null, "Create connection failed for UID " + uid);
        }

        private void connect(String appId, String certificate, String channel) throws InterruptedException {
            CountDownLatch joined = new CountDownLatch(1);
            AtomicInteger failureCode = new AtomicInteger();
            check(connection.registerObserver(new IRtcConnObserver() {
                @Override
                public void onConnected(AgoraRtcConn conn, RtcConnInfo info, int reason) {
                    joined.countDown();
                }

                @Override
                public void onConnectionFailure(AgoraRtcConn conn, RtcConnInfo info, int reason) {
                    failureCode.set(reason == 0 ? -1 : reason);
                    joined.countDown();
                }
            }), "register connection observer");
            String token = "";
            if (!certificate.isEmpty()) {
                token = new RtcTokenBuilder2().buildTokenWithUid(appId, certificate, channel, uid,
                        RtcTokenBuilder2.Role.ROLE_PUBLISHER, 600, 600);
                require(token != null && !token.isEmpty(), "Create RTC token failed");
            }
            check(connection.connect(token, channel, Integer.toString(uid)), "connect UID " + uid);
            require(joined.await(12, TimeUnit.SECONDS), "Join timeout for UID " + uid);
            check(failureCode.get(), "join UID " + uid);
        }

        @Override
        public void close() {
            try {
                connection.disconnect();
            } finally {
                connection.destroy();
            }
        }
    }
}
