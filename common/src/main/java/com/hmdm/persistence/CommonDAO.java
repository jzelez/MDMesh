/*
 *
 * Headwind MDM: Open Source Android MDM Software
 * https://h-mdm.com
 *
 * Copyright (C) 2019 Headwind Solutions LLC (http://h-sms.com)
 * Modified by the MDMesh contributors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package com.hmdm.persistence;

import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.hmdm.persistence.domain.*;
import com.hmdm.persistence.mapper.CommonMapper;
import com.hmdm.persistence.mapper.CustomerMapper;
import com.hmdm.persistence.mapper.DeviceMapper;
import com.hmdm.security.SecurityContext;
import com.hmdm.security.SecurityException;
import com.hmdm.util.ResetProtectionAccounts;

import java.util.Collections;
import java.util.List;

@Singleton
public class CommonDAO extends AbstractDAO<Settings> {
    
    private final CommonMapper mapper;
    private final CustomerMapper customerMapper;
    private final DeviceMapper deviceMapper;

    @Inject
    public CommonDAO(CommonMapper mapper, CustomerMapper customerMapper, DeviceMapper deviceMapper) {
        this.mapper = mapper;
        this.customerMapper = customerMapper;
        this.deviceMapper = deviceMapper;
    }

    public Settings getSettings() {
        return getSingleRecord(this.mapper::getSettings);
    }

    public void loadCustomerSettings(Settings settings) {
        User currentUser = SecurityContext.get()
                .getCurrentUser()
                .get();
        if (currentUser != null) {
            Customer customer = customerMapper.findCustomerById(currentUser.getCustomerId());
            if (!customer.isMaster()) {
                settings.setAccountType(customer.getAccountType());
                settings.setExpiryTime(customer.getExpiryTime());
                settings.setDeviceLimit(customer.getDeviceLimit());
                settings.setSizeLimit(customer.getSizeLimit());
            } else {
                settings.setAccountType(Customer.Primary);
            }
            Long deviceCount = deviceMapper.countAllDevicesForCustomer(currentUser.getCustomerId());
            if (deviceCount != null) {
                settings.setDeviceCount(deviceCount.intValue());
            }
        }
    }

    public void saveDefaultDesignSettings(Settings settings) {
        insertRecord(settings, this.mapper::saveDefaultDesignSettings);
    }

    public void saveLanguageSettings(Settings settings) {
        insertRecord(settings, this.mapper::saveLanguageSettings);
    }

    public void saveMiscSettings(Settings settings) {
        insertRecord(settings, s -> {
            // New devices may only be placed into a configuration of this customer
            if (s.getNewDeviceConfigurationId() != null
                    && !this.deviceMapper.isCustomerConfiguration(s.getNewDeviceConfigurationId(), s.getCustomerId())) {
                throw SecurityException.onConfigurationAccessViolation(s.getNewDeviceConfigurationId());
            }
            // ... and into a group of this customer
            if (s.getNewDeviceGroupId() != null
                    && !this.deviceMapper.isCustomerGroup(s.getNewDeviceGroupId(), s.getCustomerId())) {
                throw SecurityException.onCustomerDataAccessViolation(s.getNewDeviceGroupId(), "group");
            }
            this.mapper.saveMiscSettings(s);
        });
    }

    /** The current customer's factory reset protection accounts, in order; empty for none or without a user. */
    public List<ResetProtectionAccounts.Account> getResetProtectionAccounts() {
        return SecurityContext.get().getCurrentUser()
                .map(u -> ResetProtectionAccounts.fromColumn(this.mapper.getResetProtectionAccounts(u.getCustomerId())))
                .orElse(Collections.<ResetProtectionAccounts.Account>emptyList());
    }

    /** Replaces the current customer's factory reset protection accounts ({@link ResetProtectionAccounts#normalize}). */
    public void saveResetProtectionAccounts(List<ResetProtectionAccounts.Account> accounts) {
        SecurityContext.get().getCurrentUser().ifPresent(u -> this.mapper.saveResetProtectionAccounts(
                u.getCustomerId(), ResetProtectionAccounts.toColumn(accounts)));
    }

    /**
     * Saves the design settings of a new customer account. Super-admin only (CustomerDAO.insertCustomer).
     * @param settings
     */
    public void saveDefaultDesignSettingsBySuperAdmin(Settings settings) {
        if (SecurityContext.get().isSuperAdmin()) {
            this.mapper.saveDefaultDesignSettings(settings);
        } else {
            throw SecurityException.onAdminDataAccessViolation("save customer settings");
        }
    }

    public boolean isDatabaseInitialized() {
        return mapper.getSettingsCount() > 0;
    }

    public void executeRawQuery(String query) {
        mapper.executeRawQuery(query);
    }
}
