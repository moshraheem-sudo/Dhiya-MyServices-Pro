# MyServices Pro — Unified Billing, AAA & NOC Database Schema

All Billing/ERP entities and NOC telemetry entities stay synchronized via **stable string identifiers** and **strict per-company isolation (`companyId`)**:
- `companyId` -> Company workspace
- `regionId` -> Geographic region (`NocRegion.id`)
- `popId` -> Point of Presence / Distribution hub (`NocPop.id`)
- `siteId` -> Tower / POP site (`NocSite.id`)
- `sectorId` -> Wireless sector or OLT PON port (`NocSector.id`)
- `nodeId` / `linkedNetworkDeviceId` -> Hardware device (`NocNode.id` <-> `NetworkDevice.id`)
- `subscriberId` -> Billing subscriber (`Subscriber.id`)
- `sessionId` / `acctUniqueId` -> PPPoE/RADIUS accounting session (`PppoeSession`)
- `outageId` & `linkedTaskId` -> RCA outage linked to technician `FieldTask.id`

## 1. Billing & ERP Collections (Firestore `/users/{userId}/...` & `GuestLocalStore`)
- `Company`: `{ id, userId, name, providerType, subscriptionStatus, agentCode, cashboxOpeningBalance, providerEndpoint, ... }`
- `ServicePackage`: `{ id, companyId, name, speedMbps, durationDays, purchaseCost, sellingPrice, subManagerPrice }`
- `Subscriber`: `{ id, companyId, fullName, username, phone, packageId, status, online, debtAmount, creditBalance, fixedPrice, discountAmount, expiryDateMillis, downloadGb, uploadGb, ipAddress, macAddress, sector, ponPort }`
- `NetworkDevice`: `{ id, companyId, name, vendor, category, ipAddress, macAddress, online, signalDbm, ccqPercent, opticalRxDbm, temperatureC, subscriberId, sector, ponPort }`
- `FieldTask`: `{ id, companyId, title, taskType, priority, status, subscriberId, assigneeId, assigneeName, description }`
- `FinancialTransaction`, `RecurringExpense`, `SettlementRecord`, `InventoryItem`, `SaleRecord`, `StockMovement`, `TeamMember`, `ScratchCard`, `PortalSettings`, `AppNotification`, `MessageLog`.

## 2. Persistent Local Room NOC Database (`NocDatabase` v3 — 29 Company-Scoped Tables + `MIGRATION_1_2` & `MIGRATION_2_3`)

Every persisted NOC table includes `companyId` indexing so switching companies isolates topology, telemetry, FTTH/ODN plants, tower layouts, credentials, monitoring profiles, alerts, preventive schedules, and sessions completely, while `NocWorkspaceMode.SYNTHETIC_DEMO` remains strictly separated in memory inside `NocLocalEngine`.

### Core Hierarchy, Telemetry & AAA (Phase 3, extended in v2)
1. `noc_regions` (`NocRegionEntity`): `{ id (PK), companyId, name, code, notes }`
2. `noc_pops` (`NocPopEntity`): `{ id (PK), companyId, regionId?, name, code, address, latitude, longitude }`
3. `noc_sites` (`NocSiteEntity`): `{ id (PK), companyId, regionId?, popId?, name, code, area, latitude, longitude, gridPowerOn, upsSupported, upsBatteryPct, upsVoltageV, upsLoadWatts, upsRuntimeMin, tunnelId?, agentStatus, lastHeartbeatMillis, telemetrySource, freshness }`
4. `noc_directional_links` (`NocDirectionalLinkEntity`): `{ id (PK), companyId, fromSiteId, toSiteId, fromNodeId?, toNodeId?, label, linkType, azimuthDeg, distanceMeters, capacityMbps, measuredRxMbps, measuredTxMbps, latencyMs, freshness }`
5. `noc_sectors` (`NocSectorEntity`): `{ id (PK), companyId, siteId, name, technology, azimuthDeg, frequencyMhz, channelWidthMhz, uplinkNodeId?, capacitySubscribers, telemetrySource, freshness }`
6. `noc_nodes` (`NocNodeEntity`): `{ id (PK), companyId, siteId, sectorId?, parentNodeId?, linkedNetworkDeviceId?, name, role, vendor, firmwareVersion, ipAddress, macAddress, managementProtocol, readOnlyEnforced, reachableViaTunnelOnly, rawReachable, state, telemetrySource, telemetryQuality, cpuPct, memoryPct, temperatureC, uptimeSeconds, latencyMs, packetLossPct, rxMbps, txMbps, signalDbm, ccqPercent, opticalRxDbm, lastPollMillis, freshness, staleAfterMillis, consecutiveFailures, snmpProfileSummary }`
7. `noc_subscriber_bindings` (`NocSubscriberBindingEntity` — extended in v2): `{ id (PK), companyId, subscriberId, siteId?, sectorId?, nodeId?, networkDeviceId?, ontSerialOrMac, lastMeasuredRxMbps, lastMeasuredTxMbps, lastMeasuredAtMillis, freshness, ponPortId?, distributionBoxId?, boxPortNumber?, onuId?, pppoeSessionId?, pppoeUsername?, associationStatus?, ambiguityReasonsJoined? }`
8. `noc_pppoe_sessions` (`PppoeSessionEntity`): `{ sessionId (PK), acctUniqueId, companyId, subscriberId, subscriberName, username, nasNodeId, nasIpAddress, siteId, sectorId?, framedIpAddress, callingStationMac, status, startedAtMillis, lastInterimMillis, lastInterimSeq, uptimeSeconds, rawInOctets, rawOutOctets, totalDownloadBytes, totalUploadBytes, dailyDownloadBytes, dailyUploadBytes, monthlyDownloadBytes, monthlyUploadBytes, counterResetCount, duplicatePacketsIgnored, lastQuality, telemetrySource, freshness, subscriptionExpired }`
9. `noc_telemetry_history` (`TelemetryPointEntity`): `{ id (PK), companyId, nodeId, timestampMillis, rxMbps, txMbps, latencyMs, packetLossPct, signalDbm, temperatureC, quality, source, freshness }`
10. `noc_outages` (`NocOutageEntity` — extended in v2): `{ id (PK), companyId, siteId, siteName, sectorId?, rootNodeId, rootNodeName, title, severity, status, probableCause, confidencePct, affectedNodeIdsJoined, affectedSectorIdsJoined, affectedSubscribersCount, startedAtMillis, resolvedAtMillis?, acknowledgedBy?, linkedTaskId?, isSynthetic, targetType?, targetId?, confidenceLevel?, measurementSufficiencyNote?, notificationIdsJoined? }`
11. `noc_tunnels` (`SiteAgentTunnelEntity`): `{ id (PK), companyId, siteId, siteName, tunnelType, endpointLabel, wgPeerPublicKeyShort, tunnelCidr, allowedSubnetsJoined, status, agentVersion, pollIntervalSec, lastHeartbeatMillis, readOnlyEnforced, publicExposureBlocked, notes }`
12. `noc_device_credentials` (`DeviceCredentialEntity`): `{ id (PK), companyId, label, host, port, protocol, username, encryptedSecret (AndroidKeyStore AES-GCM KS1:), snmpPrivProtocol, readOnlyEnforced, lastUsedMillis }`

### Phase 4 FTTH/ODN, Tower Builder & Incident Linkage (Added in Room v2 via `MIGRATION_1_2`)
13. `noc_olts` (`OltDeviceEntity`): `{ id (PK), companyId, siteId?, nodeId?, networkDeviceId?, name, vendor, model, firmwareVersion, host, port, protocol, credentialProfileId?, ponSlotCount, portsPerSlot, temperatureC, uptimeSeconds, capabilities flags, status, freshness, lastPollMillis, notes? }`
14. `noc_pon_ports` (`PonPortEntity`): `{ id (PK), companyId, oltId, slotPortLabel, frame, slot, port, technology (GPON|EPON|XGS_PON), adminUp, operUp, txPowerDbm, temperatureC, voltageV, biasMa, maxOnus, onlineOnus, totalOnus, freshness, lastPollMillis, notes? }`
15. `noc_fiber_splitters` (`FiberSplitterEntity`): `{ id (PK), companyId, siteId?, oltId, ponPortId, parentSplitterId?, name, splitRatio, level, insertionLossDb, area?, freshness, notes? }`
16. `noc_distribution_boxes` (`DistributionBoxEntity`): `{ id (PK), companyId, siteId?, ponPortId, splitterId?, name, code, area, latitude?, longitude?, capacityPorts, operStatus (OK|DEGRADED|FAULT|OFFLINE), freshness, notes? }`
17. `noc_box_ports` (`DistributionBoxPortEntity`): `{ id (PK), companyId, boxId, portNumber, status (FREE|ASSIGNED|FAULTY|RESERVED), onuId?, subscriberId?, attenuationDb, notes? }`
18. `noc_onus` (`OnuDeviceEntity`): `{ id (PK), companyId, oltId, ponPortId, splitterId?, boxId?, boxPortNumber?, subscriberId?, onuIndex, serialNumber, macAddress?, vendor, model, name, status, rxPowerDbm, txPowerDbm, oltRxDbm?, temperatureC, voltageV, distanceMeters, lastDownReason?, freshness, lastPollMillis }`
19. `noc_optical_readings` (`OpticalReadingEntity`): `{ id (PK), companyId, oltId, ponPortId, onuId, timestampMillis, rxPowerDbm, txPowerDbm, oltRxDbm?, temperatureC, voltageV, source, freshness }`
20. `noc_tower_levels` (`TowerLevelEntity`): `{ id (PK), companyId, siteId, levelNumber, label, heightMeters, notes? }`
21. `noc_tower_placements` (`TowerDevicePlacementEntity`): `{ id (PK), companyId, siteId, levelId, nodeId?, sectorId?, oltId?, deviceName, role, azimuthDeg, elevationDeg, wirelessRole (NONE|MASTER|SLAVE|AP|STA), peerNodeId?, peerPlacementId?, linkMedium (WIRELESS_PTP|WIRELESS_PTMP|FIBER_TRUNK|ETHERNET), frequencyMhz, channelWidthMhz, heightMeters, notes? }`
22. `noc_incident_links` (`IncidentLinkEntity`): `{ id (PK), companyId, outageId, taskId, assigneeId?, assigneeName?, notificationId?, createdAtMillis, status }`

### Phase 5–6 Monitoring Profiles, Alerts, Windows, Preventive Maintenance & Cascade Linkage (Room v3 via `MIGRATION_2_3`)
23. `noc_monitoring_profiles` (`MonitoringProfileEntity`): `{ id (PK), companyId, name, timeoutMs, retryAttempts, retryBackoffMs, maxConcurrency, includeMikrotik, includeOlts, cadenceSource (MANUAL_ON_DEMAND|USER_CONFIGURED_LOCAL), userConfiguredIntervalMinutes? (independent local WorkManager only; never invented RE-09), latencyWarnMs, lossWarnPct, opticalWarnDbm, ponUtilWarnPct, sectorUtilWarnPct, active, updatedAtMillis }`
24. `noc_monitoring_runs` (`MonitoringRunEntity`): `{ id (PK), companyId, profileId, profileName, state (RUNNING|COMPLETED|FAILED|CANCELLED), targetsProbed, reachableCount, failedCount, unsupportedCount, durationMs, summaryLog, startedAtMillis, finishedAtMillis? }` (stranded `RUNNING` runs recover to `FAILED` on restart via `recoverInterruptedRuns`)
25. `noc_alert_records` (`AlertRecordEntity`): `{ id (PK), companyId, dedupKey, targetType, targetId, targetName, severity, state (ACTIVE|ACKNOWLEDGED|ESCALATED|SUPPRESSED_DUPLICATE|SUPPRESSED_MAINTENANCE|RESOLVED), occurrenceCount, suppressedCount, firstTriggeredMillis, lastTriggeredMillis, acknowledgedAtMillis?, acknowledgedBy?, escalatedAtMillis?, resolvedAtMillis?, linkedOutageId?, linkedTaskId?, assigneeId?, assigneeName?, summary, measurementCoverageNote, freshness }`
26. `noc_alert_timeline` (`AlertTimelineEntity`): `{ id (PK), companyId, alertId, eventType, actor, message, timestampMillis }`
27. `noc_maintenance_windows` (`MaintenanceWindowEntity`): `{ id (PK), companyId, title, targetType?, targetId?, startsAtMillis, endsAtMillis, suppressAlerts, reason, createdBy, active }`
28. `noc_preventive_schedules` (`PreventiveMaintenanceEntity`): `{ id (PK), companyId, targetType, targetId, targetName, title, cadenceDays, lastExecutedMillis?, nextDueMillis, assignedMemberId?, assignedMemberName?, healthTriggerNote, active, lastGeneratedTaskId? }`
29. `noc_device_inspections` (`DeviceInspectionEntity`): `{ id (PK), companyId, targetType, targetId, targetName, inspectorName, inspectedAtMillis, overallResult (PASS|OBSERVE|ACTION_REQUIRED|UNMEASURED), checklistSummary, measuredLatencyMs?, measuredOpticalRxDbm?, notes, freshness }`

> **Phase 6 Atomic Persistence Guarantees**:
> - `PersistentNocRepository.restoreCompanyBackupTransactional(...)` wraps full company replacement + insertion across all backup-covered Room tables inside `RoomDatabase.withTransaction`, rolling back cleanly on any SQL/constraint failure so partial imports cannot corrupt existing tenant state.
> - Company-scoped backups exclude `noc_device_credentials` and `AndroidKeyStore` secrets, while preserving `incidentLinks`, `alertTimeline`, and `userConfiguredIntervalMinutes` across schema versions v1–v3.
> - Completing a linked `FieldTask` cascades through `IncidentLinkRecord -> COMPLETED`, `NocOutage -> RESOLVED`, and matching `AlertRecord -> RESOLVED` + `AlertTimelineEvent`.

## 3. Explicit Data Freshness Classification (`DataFreshness`)
- `MEASURED`: Live measurement captured from RouterOS REST/Binary API, SNMPv2c/v3 OLT/node polling, or LAN ICMP/TCP within `staleAfterMillis`.
- `CACHED`: Valid locally stored telemetry not yet expired.
- `STALE`: Previously measured data whose age exceeds `staleAfterMillis`.
- `SIMULATED`: Explicitly labeled synthetic demo records from `NocLocalEngine` (`SYNTHETIC_DEMO` mode).
- `UNSUPPORTED`: Device responded or driver flagged capability as unsupported (e.g., NSC RTV as OLT, HTTP 404, or ASN.1 `0x80`/`0x81`/`0x82` MIB exception).
- `UNKNOWN`: No verified measurement yet (e.g., tunnel/agent down or never polled).
