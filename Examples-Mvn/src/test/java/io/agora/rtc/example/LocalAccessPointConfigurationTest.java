package io.agora.rtc.example;

import io.agora.rtc.AgoraService;
import io.agora.rtc.AgoraServiceConfig;
import io.agora.rtc.Constants;
import io.agora.rtc.LocalAccessPointConfiguration;
import io.agora.rtc.LogUploadServerInfo;
import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class LocalAccessPointConfigurationTest {
    private static final int INVALID_ARGUMENT = -Constants.ErrorCodeType.ERR_INVALID_ARGUMENT.getValue();
    private static final int NOT_INITIALIZED = -Constants.ErrorCodeType.ERR_NOT_INITIALIZED.getValue();
    private AgoraService service;

    @BeforeClass
    public static void requireJniTestProfile() {
        Assume.assumeTrue(Boolean.getBoolean("agora.runJniTests"));
    }

    @Before
    public void createService() {
        service = new AgoraService();
    }

    @After
    public void destroyService() {
        if (service != null) {
            service.destroy();
        }
    }

    @Test
    public void rejectsConfigurationBeforeInitializationAndAfterDestroy() {
        LocalAccessPointConfiguration config = localOnlyConfig();
        assertTrue(service.setGlobalLocalAccessPoint(config) < 0);
        initializeService();
        assertEquals(0, service.setGlobalLocalAccessPoint(config));

        service.destroy();
        assertEquals(NOT_INITIALIZED, service.setGlobalLocalAccessPoint(config));
    }

    @Test
    public void appliesIpListAndLogUploadSettings() {
        initializeService();
        LocalAccessPointConfiguration config = localOnlyConfig();
        config.setIpList(new String[] { "127.0.0.1", null });
        config.setIpListSize(1);
        config.setVerifyDomainName("ap.example.test");

        LogUploadServerInfo upload = config.getAdvancedConfig().getLogUploadServer();
        upload.setServerDomain("127.0.0.1");
        upload.setServerPath("/test-upload");
        upload.setServerPort(9);
        upload.setServerHttps(false);

        assertEquals(0, service.setGlobalLocalAccessPoint(config));
    }

    @Test
    public void appliesDomainListWithoutAdvancedSettings() {
        initializeService();
        LocalAccessPointConfiguration config = new LocalAccessPointConfiguration();
        config.setMode(Constants.LocalProxyMode.LocalOnly);
        config.setDomainList(new String[] { "ap.example.test" });
        config.setAdvancedConfig(null);
        assertEquals(1, config.getDomainListSize());
        assertEquals(0, service.setGlobalLocalAccessPoint(config));
    }

    @Test
    public void rejectsMissingEndpointsAndInvalidListEntries() {
        initializeService();
        assertEquals(INVALID_ARGUMENT, service.setGlobalLocalAccessPoint(null));
        assertEquals(INVALID_ARGUMENT, service.setGlobalLocalAccessPoint(new LocalAccessPointConfiguration()));

        LocalAccessPointConfiguration config = localOnlyConfig();
        config.setIpListSize(2);
        assertEquals(INVALID_ARGUMENT, service.setGlobalLocalAccessPoint(config));

        config.setIpList(new String[] { "127.0.0.1", null });
        assertEquals(INVALID_ARGUMENT, service.setGlobalLocalAccessPoint(config));

        config.setIpListSize(1);
        config.setDomainList(new String[] { " " });
        assertEquals(INVALID_ARGUMENT, service.setGlobalLocalAccessPoint(config));
    }

    @Test
    public void rejectsMissingModeAndInvalidLogUploadPort() {
        initializeService();
        LocalAccessPointConfiguration config = localOnlyConfig();
        config.setMode(null);
        assertEquals(INVALID_ARGUMENT, service.setGlobalLocalAccessPoint(config));

        config.setMode(Constants.LocalProxyMode.LocalOnly);
        config.getAdvancedConfig().getLogUploadServer().setServerPort(65536);
        assertEquals(INVALID_ARGUMENT, service.setGlobalLocalAccessPoint(config));
    }

    private void initializeService() {
        AgoraServiceConfig config = new AgoraServiceConfig();
        config.setAppId("00000000000000000000000000000001");
        config.setEnableAudioDevice(0);
        config.setLogFilePath("/dev/null");
        assertEquals(0, service.initialize(config));
    }

    private static LocalAccessPointConfiguration localOnlyConfig() {
        LocalAccessPointConfiguration config = new LocalAccessPointConfiguration();
        config.setMode(Constants.LocalProxyMode.LocalOnly);
        config.setIpList(new String[] { "127.0.0.1" });
        return config;
    }
}
