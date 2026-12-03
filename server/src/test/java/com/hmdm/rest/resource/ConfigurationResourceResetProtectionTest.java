package com.hmdm.rest.resource;

import com.hmdm.persistence.domain.Configuration;
import com.hmdm.persistence.mapper.ConfigurationMapper;
import com.hmdm.security.SecurityContext;
import com.hmdm.testsupport.Fakes;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import javax.ws.rs.BadRequestException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Scanner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** PUT /configurations with a factoryResetProtection other than on, off or null is a 400; a copy keeps it. */
public class ConfigurationResourceResetProtectionTest {

    @Before
    public void setUp() {
        SecurityContext.init(Fakes.user(5, 1, "configurations"));
    }

    @After
    public void tearDown() {
        SecurityContext.release();
    }

    private static Configuration withMode(String mode) {
        Configuration c = new Configuration();
        c.setId(3);
        c.setName("warehouse");
        c.setApplications(new ArrayList<>());
        c.setFactoryResetProtection(mode);
        return c;
    }

    @Test(expected = BadRequestException.class)
    public void anUnknownModeIsABadRequest() {
        new ConfigurationResource().updateConfiguration(withMode("ON"));
    }

    @Test(expected = BadRequestException.class)
    public void anEmptyModeIsABadRequest() {
        new ConfigurationResource().updateConfiguration(withMode(""));
    }

    @Test(expected = BadRequestException.class)
    public void aModeLongerThanTheColumnIsABadRequest() {
        new ConfigurationResource().updateConfiguration(withMode("onPleaseProtectIt"));
    }

    @Test
    public void onOffAndNotManagedPassTheCheck() {
        for (String mode : Arrays.asList("on", "off", null)) {
            try {
                // No DAO is wired, so a mode that passes fails further on, past the check.
                new ConfigurationResource().updateConfiguration(withMode(mode));
            } catch (BadRequestException e) {
                fail("factoryResetProtection " + mode + " was refused");
            } catch (RuntimeException pastTheCheck) {
                // expected
            }
        }
    }

    @Test
    public void aCopyKeepsTheMode() {
        assertEquals("on", withMode("on").newCopy().getFactoryResetProtection());
        assertEquals("off", withMode("off").newCopy().getFactoryResetProtection());
    }

    @Test
    public void theModeIsWrittenOnInsertAndUpdate() {
        String update = Fakes.sqlOf(ConfigurationMapper.class, "updateConfiguration");
        assertTrue(update, update.contains("factoryResetProtection=#{factoryResetProtection}"));
        InputStream in = ConfigurationMapper.class.getResourceAsStream("ConfigurationMapper.xml");
        String xml = new Scanner(in, StandardCharsets.UTF_8.name()).useDelimiter("\\A").next();
        String insert = xml.substring(xml.indexOf("<insert id=\"insertConfiguration\""));
        insert = insert.substring(0, insert.indexOf("</insert>"));
        assertTrue(insert, insert.contains("connectivityMode, factoryResetProtection,"));
        assertTrue(insert, insert.contains("#{connectivityMode}, #{factoryResetProtection},"));
    }
}
