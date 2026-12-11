package com.example.noc.repository

import com.example.core.utils.NetworkProbeHelper
import com.example.data.model.NetworkDevice
import com.example.data.model.Subscriber
import com.example.noc.adapters.MikroTikRouterOsClient
import com.example.noc.engine.AccountingAndCounterEngine
import com.example.noc.engine.RootCauseAnalyzer
import com.example.data.model.DeviceVendor
import com.example.noc.adapters.FiberOltDriverRegistry
import com.example.noc.engine.SubscriberAssociationEngine
import com.example.noc.model.BoxPortStatus
import com.example.noc.model.DataFreshness
import com.example.noc.model.DistributionBox
import com.example.noc.model.DistributionBoxPort
import com.example.noc.model.DistributionBoxStatus
import com.example.noc.model.FiberSplitter
import com.example.noc.model.IncidentLinkRecord
import com.example.noc.model.ManagementProtocol
import com.example.noc.model.NocDeviceRole
import com.example.noc.model.NocNode
import com.example.noc.model.NocNodeRole
import com.example.noc.model.NocNodeState
import com.example.noc.model.NocOutage
import com.example.noc.model.NocSector
import com.example.noc.model.NocSite
import com.example.noc.model.NocSnapshot
import com.example.noc.model.OltDevice
import com.example.noc.model.OnuDevice
import com.example.noc.model.OnuOperStatus
import com.example.noc.model.OpticalReadingSample
import com.example.noc.model.OutageStatus
import com.example.noc.model.PonPort
import com.example.noc.model.PonTechnology
import com.example.noc.model.PppoeSession
import com.example.noc.model.PppoeSessionStatus
import com.example.noc.model.RadiusInterimUpdate
import com.example.noc.model.SectorTechnology
import com.example.noc.model.SiteAgentTunnel
import com.example.noc.model.TelemetryPoint
import com.example.noc.model.TelemetryQuality
import com.example.noc.model.TelemetrySource
import com.example.noc.model.TowerDevicePlacement
import com.example.noc.model.TowerLevel
import com.example.noc.model.TowerLinkMedium
import com.example.noc.model.TunnelStatus
import com.example.noc.model.TunnelType
import com.example.noc.model.WirelessLinkRole
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

/**
 * Local NOC state engine seeded with clearly-labeled SYNTHETIC TELEMETRY
 * linked via stable IDs to existing ERP companies, subscribers, and network devices.
 */
class NocLocalEngine {

    private val _state = MutableStateFlow(createInitialSeed())
    val state: StateFlow<NocSnapshot> = _state.asStateFlow()

    private var cachedSubscribers: List<Subscriber> = emptyList()

    private fun createInitialSeed(): NocSnapshot {
        val now = System.currentTimeMillis()
        val compNoor = "comp_noor"
        val compDijla = "comp_dijla"

        val sites = listOf(
            NocSite(
                id = "site_noor_core",
                companyId = compNoor,
                name = "برج المركز الرئيسي - الجادرية",
                code = "POP-MAIN-01",
                area = "حي الجامعة / الجادرية",
                latitude = 33.2852,
                longitude = 44.3761,
                gridPowerOn = true,
                upsSupported = true,
                upsBatteryPct = 98,
                upsVoltageV = 223.4,
                upsLoadWatts = 410,
                upsRuntimeMin = 185,
                tunnelId = "tun_main_wg",
                agentStatus = TunnelStatus.CONNECTED,
                lastHeartbeatMillis = now - 15_000L
            ),
            NocSite(
                id = "site_tower_north",
                companyId = compNoor,
                name = "برج الشمال - حي الخضراء",
                code = "TWR-NORTH-02",
                area = "حي الخضراء",
                latitude = 33.3291,
                longitude = 44.2945,
                gridPowerOn = false,
                upsSupported = true,
                upsBatteryPct = 74,
                upsVoltageV = 219.8,
                upsLoadWatts = 260,
                upsRuntimeMin = 92,
                tunnelId = "tun_north_agent",
                agentStatus = TunnelStatus.CONNECTED,
                lastHeartbeatMillis = now - 22_000L
            ),
            NocSite(
                id = "site_dijla_east",
                companyId = compDijla,
                name = "برج دجلة - الأعظمية",
                code = "TWR-DIJLA-01",
                area = "الأعظمية",
                latitude = 33.3680,
                longitude = 44.3652,
                gridPowerOn = true,
                upsSupported = false,
                upsBatteryPct = 0,
                upsVoltageV = 221.0,
                upsLoadWatts = 180,
                upsRuntimeMin = 0,
                tunnelId = "tun_dijla_wg",
                agentStatus = TunnelStatus.CONNECTED,
                lastHeartbeatMillis = now - 18_000L
            )
        )

        val sectors = listOf(
            NocSector(
                id = "sec_olt_east_01",
                companyId = compNoor,
                siteId = "site_noor_core",
                name = "OLT-East-01",
                technology = SectorTechnology.GPON_PORT,
                azimuthDeg = 90,
                frequencyMhz = 1490,
                channelWidthMhz = 0,
                uplinkNodeId = "node_olt_huawei",
                capacitySubscribers = 128
            ),
            NocSector(
                id = "sec_olt_west_02",
                companyId = compNoor,
                siteId = "site_noor_core",
                name = "OLT-West-02",
                technology = SectorTechnology.GPON_PORT,
                azimuthDeg = 270,
                frequencyMhz = 1490,
                channelWidthMhz = 0,
                uplinkNodeId = "node_olt_huawei",
                capacitySubscribers = 128
            ),
            NocSector(
                id = "sec_north_s2",
                companyId = compNoor,
                siteId = "site_tower_north",
                name = "Tower-North-S2",
                technology = SectorTechnology.WIRELESS_SECTOR,
                azimuthDeg = 140,
                frequencyMhz = 5540,
                channelWidthMhz = 40,
                uplinkNodeId = "node_ap_north_s2",
                capacitySubscribers = 45
            ),
            NocSector(
                id = "sec_dijla_s1",
                companyId = compDijla,
                siteId = "site_dijla_east",
                name = "Dijla-Sector-1",
                technology = SectorTechnology.WIRELESS_SECTOR,
                azimuthDeg = 45,
                frequencyMhz = 5620,
                channelWidthMhz = 40,
                uplinkNodeId = "node_dijla_ap1",
                capacitySubscribers = 50
            )
        )

        val nodes = listOf(
            NocNode(
                id = "node_core_ccr",
                companyId = compNoor,
                siteId = "site_noor_core",
                parentNodeId = null,
                name = "MikroTik CCR2116 Core-BNG",
                role = NocNodeRole.CORE_ROUTER,
                vendor = "MIKROTIK",
                firmwareVersion = "7.15.3",
                ipAddress = "10.250.0.1",
                macAddress = "48:A9:8A:01:02:03",
                managementProtocol = ManagementProtocol.ROUTEROS_REST,
                cpuPct = 24,
                memoryPct = 38,
                temperatureC = 46.0,
                uptimeSeconds = 86400L * 42,
                latencyMs = 2L,
                packetLossPct = 0.0,
                rxMbps = 1840.0,
                txMbps = 420.0,
                snmpProfileSummary = "RouterOS REST + RADIUS CoA (RO)",
                lastPollMillis = now - 12_000L
            ),
            NocNode(
                id = "node_core_sw",
                companyId = compNoor,
                siteId = "site_noor_core",
                parentNodeId = "node_core_ccr",
                name = "Cisco Nexus Dist-SW01",
                role = NocNodeRole.SWITCH,
                vendor = "CISCO",
                firmwareVersion = "IOS-XE 17.9",
                ipAddress = "10.250.0.2",
                macAddress = "00:1A:2B:3C:4D:5E",
                managementProtocol = ManagementProtocol.SNMPV3,
                cpuPct = 15,
                memoryPct = 41,
                temperatureC = 43.0,
                uptimeSeconds = 86400L * 42,
                latencyMs = 3L,
                packetLossPct = 0.0,
                rxMbps = 1420.0,
                txMbps = 315.0,
                lastPollMillis = now - 14_000L
            ),
            NocNode(
                id = "node_olt_huawei",
                companyId = compNoor,
                siteId = "site_noor_core",
                parentNodeId = "node_core_sw",
                linkedNetworkDeviceId = "dev_olt1",
                name = "OLT Huawei MA5608T - Main",
                role = NocNodeRole.OLT,
                vendor = "HUAWEI",
                firmwareVersion = "V800R018C10",
                ipAddress = "192.168.88.10",
                macAddress = "48:FD:8E:11:22:33",
                managementProtocol = ManagementProtocol.SNMPV3,
                cpuPct = 21,
                memoryPct = 49,
                temperatureC = 44.5,
                uptimeSeconds = 86400L * 29,
                latencyMs = 4L,
                packetLossPct = 0.0,
                rxMbps = 980.0,
                txMbps = 240.0,
                opticalRxDbm = -16.4,
                snmpProfileSummary = "SNMPv3 AuthPriv + GPON DOM MIB",
                lastPollMillis = now - 16_000L
            ),
            NocNode(
                id = "node_ups_main",
                companyId = compNoor,
                siteId = "site_noor_core",
                parentNodeId = "node_core_sw",
                name = "APC SmartUPS-3000 POP-Main",
                role = NocNodeRole.UPS_POWER,
                vendor = "OTHER",
                firmwareVersion = "APC SmartUPS MIB 4.3",
                ipAddress = "10.250.0.15",
                managementProtocol = ManagementProtocol.SNMPV3,
                cpuPct = 5,
                memoryPct = 20,
                temperatureC = 31.0,
                uptimeSeconds = 86400L * 85,
                latencyMs = 5L,
                rxMbps = 0.1,
                txMbps = 0.1,
                snmpProfileSummary = "SNMPv3 PowerNet-MIB (Battery 98%)",
                lastPollMillis = now - 20_000L
            ),
            NocNode(
                id = "node_north_router",
                companyId = compNoor,
                siteId = "site_tower_north",
                parentNodeId = "node_core_ccr",
                name = "MikroTik RB4011 Tower-North",
                role = NocNodeRole.TOWER_ROUTER,
                vendor = "MIKROTIK",
                firmwareVersion = "7.14.2",
                ipAddress = "10.250.2.1",
                macAddress = "DC:2C:6E:55:66:77",
                managementProtocol = ManagementProtocol.ROUTEROS_REST,
                cpuPct = 31,
                memoryPct = 44,
                temperatureC = 49.0,
                uptimeSeconds = 86400L * 11,
                latencyMs = 11L,
                packetLossPct = 0.2,
                rxMbps = 310.0,
                txMbps = 82.0,
                lastPollMillis = now - 18_000L
            ),
            NocNode(
                id = "node_ap_north_s2",
                companyId = compNoor,
                siteId = "site_tower_north",
                sectorId = "sec_north_s2",
                parentNodeId = "node_north_router",
                name = "Ubiquiti Rocket Prism - S2",
                role = NocNodeRole.ACCESS_POINT,
                vendor = "UBIQUITI",
                firmwareVersion = "airOS 8.7.11",
                ipAddress = "10.250.2.12",
                macAddress = "78:8A:20:44:21:00",
                managementProtocol = ManagementProtocol.SNMPV3,
                cpuPct = 42,
                memoryPct = 52,
                temperatureC = 51.0,
                uptimeSeconds = 86400L * 11,
                latencyMs = 15L,
                packetLossPct = 1.1,
                rxMbps = 148.0,
                txMbps = 42.0,
                signalDbm = -59,
                ccqPercent = 91,
                lastPollMillis = now - 20_000L
            ),
            NocNode(
                id = "node_cpe_mustafa",
                companyId = compNoor,
                siteId = "site_tower_north",
                sectorId = "sec_north_s2",
                parentNodeId = "node_ap_north_s2",
                linkedNetworkDeviceId = "dev_cpe2",
                name = "LiteBeam-Mustafa-S2",
                role = NocNodeRole.CPE_ONT,
                vendor = "UBIQUITI",
                firmwareVersion = "airOS 8.7.5",
                ipAddress = "10.20.4.42",
                macAddress = "C8:3A:35:44:21:0B",
                managementProtocol = ManagementProtocol.SNMPV3,
                cpuPct = 36,
                memoryPct = 48,
                temperatureC = 48.0,
                uptimeSeconds = 15_000L,
                latencyMs = 38L,
                packetLossPct = 3.5,
                rxMbps = 34.0,
                txMbps = 8.4,
                signalDbm = -79,
                ccqPercent = 68,
                lastPollMillis = now - 24_000L
            ),
            NocNode(
                id = "node_dijla_router",
                companyId = compDijla,
                siteId = "site_dijla_east",
                parentNodeId = null,
                name = "MikroTik CCR1009 Dijla-Core",
                role = NocNodeRole.TOWER_ROUTER,
                vendor = "MIKROTIK",
                firmwareVersion = "6.49.13",
                ipAddress = "172.16.10.1",
                macAddress = "64:D1:54:88:99:00",
                managementProtocol = ManagementProtocol.ROUTEROS_API_TLS,
                cpuPct = 28,
                memoryPct = 35,
                temperatureC = 45.0,
                uptimeSeconds = 86400L * 19,
                latencyMs = 9L,
                packetLossPct = 0.0,
                rxMbps = 225.0,
                txMbps = 54.0,
                lastPollMillis = now - 19_000L
            ),
            NocNode(
                id = "node_dijla_ap1",
                companyId = compDijla,
                siteId = "site_dijla_east",
                sectorId = "sec_dijla_s1",
                parentNodeId = "node_dijla_router",
                name = "Mimosa A5c Dijla-S1",
                role = NocNodeRole.ACCESS_POINT,
                vendor = "MIMOSA",
                firmwareVersion = "2.8.1",
                ipAddress = "172.16.10.5",
                macAddress = "20:B5:C6:10:20:30",
                managementProtocol = ManagementProtocol.SNMPV3,
                cpuPct = 29,
                memoryPct = 40,
                temperatureC = 47.0,
                uptimeSeconds = 86400L * 19,
                latencyMs = 11L,
                packetLossPct = 0.4,
                rxMbps = 180.0,
                txMbps = 46.0,
                signalDbm = -54,
                ccqPercent = 96,
                lastPollMillis = now - 19_000L
            )
        )

        val tunnels = listOf(
            SiteAgentTunnel(
                id = "tun_main_wg",
                companyId = compNoor,
                siteId = "site_noor_core",
                siteName = "برج المركز الرئيسي - الجادرية",
                tunnelType = TunnelType.WIREGUARD,
                endpointLabel = "wg-pop-main.internal:51820",
                wgPeerPublicKeyShort = "x8K2...9mPQ=",
                tunnelCidr = "10.250.250.2/30",
                allowedPrivateSubnets = listOf("10.250.0.0/24", "192.168.88.0/24"),
                status = TunnelStatus.CONNECTED,
                agentVersion = "WireGuard-KMOD + FreeRADIUS-Exporter 1.4",
                pollIntervalSec = 30,
                lastHeartbeatMillis = now - 10_000L,
                notes = "نفق مشفر مع حجب تام لوصول الإدارة من الإنترنت العام"
            ),
            SiteAgentTunnel(
                id = "tun_north_agent",
                companyId = compNoor,
                siteId = "site_tower_north",
                siteName = "برج الشمال - حي الخضراء",
                tunnelType = TunnelType.SITE_AGENT,
                endpointLabel = "agent-north-02.internal (NAT Traversal)",
                wgPeerPublicKeyShort = "m4R9...2vLT=",
                tunnelCidr = "10.250.250.6/30",
                allowedPrivateSubnets = listOf("10.250.2.0/24", "10.20.4.0/24"),
                status = TunnelStatus.CONNECTED,
                agentVersion = "MySvcs-EdgeAgent v1.2 (Go / Read-Only)",
                pollIntervalSec = 30,
                lastHeartbeatMillis = now - 15_000L,
                notes = "وكيل خفيف خلف CGNAT يسحب SNMPv3 و RouterOS REST ويرفع القياسات"
            ),
            SiteAgentTunnel(
                id = "tun_dijla_wg",
                companyId = compDijla,
                siteId = "site_dijla_east",
                siteName = "برج دجلة - الأعظمية",
                tunnelType = TunnelType.WIREGUARD,
                endpointLabel = "wg-dijla-01.internal:51820",
                wgPeerPublicKeyShort = "p7W1...8zXY=",
                tunnelCidr = "10.250.250.10/30",
                allowedPrivateSubnets = listOf("172.16.10.0/24"),
                status = TunnelStatus.CONNECTED,
                agentVersion = "WireGuard + RouterOS v6 API-SSL",
                pollIntervalSec = 45,
                lastHeartbeatMillis = now - 18_000L,
                notes = "نفق مخصص لراوتر CCR1009 عبر IP داخلي"
            )
        )

        val sessions = listOf(
            PppoeSession(
                sessionId = "810004a1",
                acctUniqueId = "uniq_ali_01",
                companyId = compNoor,
                subscriberId = "sub_ali",
                subscriberName = "علي حسين الجبوري",
                username = "ali_ftth",
                nasNodeId = "node_core_ccr",
                nasIpAddress = "10.250.0.1",
                siteId = "site_noor_core",
                sectorId = "sec_olt_east_01",
                framedIpAddress = "10.20.4.15",
                callingStationMac = "A4:2B:8C:11:90:FE",
                status = PppoeSessionStatus.ACTIVE,
                startedAtMillis = now - 51_720_000L,
                lastInterimMillis = now - 45_000L,
                lastInterimSeq = 14L,
                uptimeSeconds = 51_720L,
                rawInOctets = 8_420_000_000L,
                rawOutOctets = 1_940_000_000L,
                totalDownloadBytes = 8_420_000_000L,
                totalUploadBytes = 1_940_000_000L,
                dailyDownloadBytes = 6_100_000_000L,
                dailyUploadBytes = 1_200_000_000L,
                monthlyDownloadBytes = 184_500_000_000L,
                monthlyUploadBytes = 41_200_000_000L,
                telemetrySource = TelemetrySource.SYNTHETIC_DEMO
            ),
            PppoeSession(
                sessionId = "810004b9",
                acctUniqueId = "uniq_mustafa_02",
                companyId = compNoor,
                subscriberId = "sub_mustafa",
                subscriberName = "مصطفى كريم السعدي",
                username = "mustafa_net",
                nasNodeId = "node_north_router",
                nasIpAddress = "10.250.2.1",
                siteId = "site_tower_north",
                sectorId = "sec_north_s2",
                framedIpAddress = "10.20.4.42",
                callingStationMac = "C8:3A:35:44:21:0B",
                status = PppoeSessionStatus.ACTIVE,
                startedAtMillis = now - 15_000_000L,
                lastInterimMillis = now - 55_000L,
                lastInterimSeq = 8L,
                uptimeSeconds = 15_000L,
                rawInOctets = 2_310_000_000L,
                rawOutOctets = 480_000_000L,
                totalDownloadBytes = 2_310_000_000L,
                totalUploadBytes = 480_000_000L,
                dailyDownloadBytes = 2_310_000_000L,
                dailyUploadBytes = 480_000_000L,
                monthlyDownloadBytes = 96_000_000_000L,
                monthlyUploadBytes = 18_400_000_000L,
                telemetrySource = TelemetrySource.SYNTHETIC_DEMO
            ),
            PppoeSession(
                sessionId = "810003c7",
                acctUniqueId = "uniq_sara_03",
                companyId = compNoor,
                subscriberId = "sub_sara",
                subscriberName = "سارة محمد العبيدي",
                username = "sara_pro",
                nasNodeId = "node_core_ccr",
                nasIpAddress = "10.250.0.1",
                siteId = "site_noor_core",
                sectorId = "sec_olt_west_02",
                framedIpAddress = "10.20.8.19",
                callingStationMac = "D4:6E:0E:77:12:CA",
                status = PppoeSessionStatus.EXPIRED_BLOCKED,
                startedAtMillis = now - 172_800_000L,
                lastInterimMillis = now - 3_600_000L,
                lastInterimSeq = 42L,
                uptimeSeconds = 0L,
                rawInOctets = 12_400_000_000L,
                rawOutOctets = 3_100_000_000L,
                totalDownloadBytes = 12_400_000_000L,
                totalUploadBytes = 3_100_000_000L,
                dailyDownloadBytes = 0L,
                dailyUploadBytes = 0L,
                monthlyDownloadBytes = 412_800_000_000L,
                monthlyUploadBytes = 92_100_000_000L,
                subscriptionExpired = true,
                telemetrySource = TelemetrySource.SYNTHETIC_DEMO
            ),
            PppoeSession(
                sessionId = "810004d2",
                acctUniqueId = "uniq_zainab_04",
                companyId = compNoor,
                subscriberId = "sub_zainab",
                subscriberName = "زينب طارق الموسوي",
                username = "zainab_home",
                nasNodeId = "node_core_ccr",
                nasIpAddress = "10.250.0.1",
                siteId = "site_noor_core",
                sectorId = "sec_olt_east_01",
                framedIpAddress = "10.20.5.88",
                callingStationMac = "50:C7:BF:22:31:99",
                status = PppoeSessionStatus.ACTIVE,
                startedAtMillis = now - 3_900_000L,
                lastInterimMillis = now - 70_000L,
                lastInterimSeq = 3L,
                uptimeSeconds = 3_900L,
                rawInOctets = 950_000_000L,
                rawOutOctets = 190_000_000L,
                totalDownloadBytes = 950_000_000L,
                totalUploadBytes = 190_000_000L,
                dailyDownloadBytes = 950_000_000L,
                dailyUploadBytes = 190_000_000L,
                monthlyDownloadBytes = 44_200_000_000L,
                monthlyUploadBytes = 9_000_000_000L,
                telemetrySource = TelemetrySource.SYNTHETIC_DEMO
            ),
            PppoeSession(
                sessionId = "820001e5",
                acctUniqueId = "uniq_hasan_05",
                companyId = compDijla,
                subscriberId = "sub_hasan",
                subscriberName = "حسن فاضل الدليمي",
                username = "hasan_w",
                nasNodeId = "node_dijla_router",
                nasIpAddress = "172.16.10.1",
                siteId = "site_dijla_east",
                sectorId = "sec_dijla_s1",
                framedIpAddress = "172.16.10.12",
                callingStationMac = "00:15:6D:33:44:55",
                status = PppoeSessionStatus.ACTIVE,
                startedAtMillis = now - 28_800_000L,
                lastInterimMillis = now - 30_000L,
                lastInterimSeq = 11L,
                uptimeSeconds = 28_800L,
                rawInOctets = 4_200_000_000L,
                rawOutOctets = 880_000_000L,
                totalDownloadBytes = 4_200_000_000L,
                totalUploadBytes = 880_000_000L,
                dailyDownloadBytes = 4_200_000_000L,
                dailyUploadBytes = 880_000_000L,
                monthlyDownloadBytes = 62_000_000_000L,
                monthlyUploadBytes = 12_000_000_000L,
                telemetrySource = TelemetrySource.SYNTHETIC_DEMO
            )
        )

        val history = buildList {
            nodes.filter { it.role != NocNodeRole.UPS_POWER }.forEach { node ->
                for (i in 11 downTo 0) {
                    val jitter = ((i * 7 + node.name.length) % 15) - 7
                    add(
                        TelemetryPoint(
                            timestampMillis = now - i * 300_000L,
                            nodeId = node.id,
                            rxMbps = (node.rxMbps + jitter * 4.2).coerceAtLeast(1.0),
                            txMbps = (node.txMbps + jitter * 1.1).coerceAtLeast(0.5),
                            latencyMs = (node.latencyMs + (i % 4)).coerceAtLeast(1L),
                            packetLossPct = node.packetLossPct,
                            signalDbm = node.signalDbm + (i % 3) - 1,
                            temperatureC = node.temperatureC + ((i % 3) * 0.4)
                        )
                    )
                }
            }
        }

        val olts = listOf(
            OltDevice(
                id = "olt_huawei_main",
                companyId = compNoor,
                siteId = "site_noor_core",
                nodeId = "node_olt_huawei",
                networkDeviceId = "dev_olt1",
                name = "OLT Huawei MA5608T - Main",
                vendor = DeviceVendor.HUAWEI,
                model = "MA5608T",
                firmwareVersion = "V800R018C10",
                host = "192.168.88.10",
                port = 161,
                protocol = ManagementProtocol.SNMPV3,
                ponSlotCount = 2,
                portsPerSlot = 8,
                temperatureC = 44.5,
                uptimeSeconds = 86400L * 29,
                capabilities = FiberOltDriverRegistry.capabilityMatrixFor(DeviceVendor.HUAWEI),
                status = NocNodeState.ONLINE,
                freshness = DataFreshness.SIMULATED,
                lastPollMillis = now - 20_000L
            ),
            OltDevice(
                id = "olt_zte_west",
                companyId = compNoor,
                siteId = "site_noor_core",
                name = "OLT ZTE ZXA10 C320 - West",
                vendor = DeviceVendor.ZTE,
                model = "ZXA10 C320",
                firmwareVersion = "V2.1.0",
                host = "192.168.88.12",
                port = 161,
                protocol = ManagementProtocol.SNMPV3,
                ponSlotCount = 2,
                portsPerSlot = 8,
                temperatureC = 41.2,
                uptimeSeconds = 86400L * 18,
                capabilities = FiberOltDriverRegistry.capabilityMatrixFor(DeviceVendor.ZTE),
                status = NocNodeState.ONLINE,
                freshness = DataFreshness.SIMULATED,
                lastPollMillis = now - 25_000L
            )
        )

        val ponPorts = listOf(
            PonPort(
                id = "pon_hw_013",
                companyId = compNoor,
                oltId = "olt_huawei_main",
                slotPortLabel = "0/1/3",
                frame = 0, slot = 1, port = 3,
                technology = PonTechnology.GPON,
                adminUp = true, operUp = true,
                txPowerDbm = 3.6, temperatureC = 43.0, voltageV = 3.31, biasMa = 19.2,
                maxOnus = 128, onlineOnus = 2, totalOnus = 3,
                freshness = DataFreshness.SIMULATED, lastPollMillis = now - 20_000L
            ),
            PonPort(
                id = "pon_zte_021",
                companyId = compNoor,
                oltId = "olt_zte_west",
                slotPortLabel = "0/2/1",
                frame = 0, slot = 2, port = 1,
                technology = PonTechnology.GPON,
                adminUp = true, operUp = true,
                txPowerDbm = 2.9, temperatureC = 40.8, voltageV = 3.29, biasMa = 17.5,
                maxOnus = 128, onlineOnus = 1, totalOnus = 2,
                freshness = DataFreshness.SIMULATED, lastPollMillis = now - 25_000L
            )
        )

        val splitters = listOf(
            FiberSplitter(
                id = "spl_east_l1",
                companyId = compNoor,
                siteId = "site_noor_core",
                oltId = "olt_huawei_main",
                ponPortId = "pon_hw_013",
                name = "FDT-1 Splitter A (1:8)",
                splitRatio = "1:8",
                level = 1,
                insertionLossDb = 10.4,
                area = "حي الجامعة",
                freshness = DataFreshness.SIMULATED
            ),
            FiberSplitter(
                id = "spl_west_l1",
                companyId = compNoor,
                siteId = "site_noor_core",
                oltId = "olt_zte_west",
                ponPortId = "pon_zte_021",
                name = "FDT-2 Splitter B (1:16)",
                splitRatio = "1:16",
                level = 1,
                insertionLossDb = 13.8,
                area = "المنصور",
                freshness = DataFreshness.SIMULATED
            )
        )

        val distributionBoxes = listOf(
            DistributionBox(
                id = "box_jameaa_01",
                companyId = compNoor,
                siteId = "site_noor_core",
                ponPortId = "pon_hw_013",
                splitterId = "spl_east_l1",
                name = "NAP Box 01 - الجامعة",
                code = "NAP-JM-01",
                area = "حي الجامعة",
                capacityPorts = 8,
                operStatus = DistributionBoxStatus.OK,
                freshness = DataFreshness.SIMULATED
            ),
            DistributionBox(
                id = "box_mansour_02",
                companyId = compNoor,
                siteId = "site_noor_core",
                ponPortId = "pon_zte_021",
                splitterId = "spl_west_l1",
                name = "NAP Box 02 - المنصور",
                code = "NAP-MN-02",
                area = "المنصور",
                capacityPorts = 8,
                operStatus = DistributionBoxStatus.OK,
                freshness = DataFreshness.SIMULATED
            )
        )

        val boxPorts = listOf(
            DistributionBoxPort("bp_jm_1", compNoor, "box_jameaa_01", 1, BoxPortStatus.ASSIGNED, onuId = "onu_ali_1", subscriberId = "sub_ali", attenuationDb = 19.2),
            DistributionBoxPort("bp_jm_2", compNoor, "box_jameaa_01", 2, BoxPortStatus.ASSIGNED, onuId = "onu_ahmad_2", subscriberId = "sub_trial1", attenuationDb = 20.5),
            DistributionBoxPort("bp_jm_3", compNoor, "box_jameaa_01", 3, BoxPortStatus.FREE),
            DistributionBoxPort("bp_jm_4", compNoor, "box_jameaa_01", 4, BoxPortStatus.FAULTY, notes = "كيبل مكسور"),
            DistributionBoxPort("bp_mn_1", compNoor, "box_mansour_02", 1, BoxPortStatus.ASSIGNED, onuId = "onu_sara_3", subscriberId = "sub_sara", attenuationDb = 24.8),
            DistributionBoxPort("bp_mn_2", compNoor, "box_mansour_02", 2, BoxPortStatus.FREE)
        )

        val onus = listOf(
            OnuDevice(
                id = "onu_ali_1",
                companyId = compNoor,
                oltId = "olt_huawei_main",
                ponPortId = "pon_hw_013",
                splitterId = "spl_east_l1",
                boxId = "box_jameaa_01",
                boxPortNumber = 1,
                subscriberId = "sub_ali",
                onuIndex = 1,
                serialNumber = "HWTC48575441",
                macAddress = "A4:2B:8C:11:90:FE",
                vendor = DeviceVendor.HUAWEI,
                model = "HG8245H",
                name = "ONT علي حسين الجبوري",
                status = OnuOperStatus.ONLINE,
                rxPowerDbm = -18.4,
                txPowerDbm = 2.2,
                oltRxDbm = -20.1,
                temperatureC = 39.5,
                voltageV = 3.29,
                distanceMeters = 485,
                freshness = DataFreshness.SIMULATED,
                lastPollMillis = now - 20_000L
            ),
            OnuDevice(
                id = "onu_ahmad_2",
                companyId = compNoor,
                oltId = "olt_huawei_main",
                ponPortId = "pon_hw_013",
                splitterId = "spl_east_l1",
                boxId = "box_jameaa_01",
                boxPortNumber = 2,
                subscriberId = "sub_trial1",
                onuIndex = 2,
                serialNumber = "HWTC48575442",
                vendor = DeviceVendor.HUAWEI,
                model = "EG8141A5",
                name = "ONT أحمد سلام",
                status = OnuOperStatus.ONLINE,
                rxPowerDbm = -21.1,
                txPowerDbm = 1.9,
                oltRxDbm = -22.8,
                temperatureC = 41.0,
                voltageV = 3.27,
                distanceMeters = 720,
                freshness = DataFreshness.SIMULATED,
                lastPollMillis = now - 20_000L
            ),
            OnuDevice(
                id = "onu_sara_3",
                companyId = compNoor,
                oltId = "olt_zte_west",
                ponPortId = "pon_zte_021",
                splitterId = "spl_west_l1",
                boxId = "box_mansour_02",
                boxPortNumber = 1,
                subscriberId = "sub_sara",
                onuIndex = 1,
                serialNumber = "ZTEGC0011223",
                macAddress = "D4:6E:0E:77:12:CA",
                vendor = DeviceVendor.ZTE,
                model = "F660",
                name = "ONT سارة العبيدي",
                status = OnuOperStatus.DYING_GASP,
                rxPowerDbm = -27.4,
                txPowerDbm = 1.4,
                oltRxDbm = -29.2,
                temperatureC = 46.2,
                voltageV = 3.18,
                distanceMeters = 1320,
                lastDownReason = "DyingGasp (Power Off)",
                freshness = DataFreshness.SIMULATED,
                lastPollMillis = now - 25_000L
            )
        )

        val opticalHistory = buildList {
            onus.forEach { onu ->
                for (i in 7 downTo 0) {
                    val wave = ((i % 4) - 1.5) * 0.25
                    add(
                        OpticalReadingSample(
                            id = "opt_${onu.id}_$i",
                            companyId = compNoor,
                            oltId = onu.oltId,
                            ponPortId = onu.ponPortId,
                            onuId = onu.id,
                            timestampMillis = now - i * 900_000L,
                            rxPowerDbm = onu.rxPowerDbm + wave,
                            txPowerDbm = onu.txPowerDbm,
                            oltRxDbm = onu.oltRxDbm?.plus(wave),
                            temperatureC = onu.temperatureC + (i % 3) * 0.3,
                            voltageV = onu.voltageV,
                            source = TelemetrySource.SYNTHETIC_DEMO,
                            freshness = DataFreshness.SIMULATED
                        )
                    )
                }
            }
        }

        val towerLevels = listOf(
            TowerLevel("lvl_core_1", compNoor, "site_noor_core", 1, "غرفة الراك والـ OLT", 3.0, "مكيّف + UPS 3000VA"),
            TowerLevel("lvl_core_2", compNoor, "site_noor_core", 2, "منصة الوصلة الخلفية PtP", 24.0, "صحن 60GHz + 5GHz الاحتياطي"),
            TowerLevel("lvl_north_1", compNoor, "site_tower_north", 1, "كابينة البرج والراوتر", 2.0, "راوتر RB4011 + بطاريات"),
            TowerLevel("lvl_north_2", compNoor, "site_tower_north", 2, "سكترات التوزيع 140°", 28.0, "Sector 2 + PtP Backhaul")
        )

        val towerPlacements = listOf(
            TowerDevicePlacement(
                id = "plc_core_olt", companyId = compNoor, siteId = "site_noor_core", levelId = "lvl_core_1",
                nodeId = "node_olt_huawei", oltId = "olt_huawei_main", deviceName = "OLT Huawei MA5608T",
                role = NocDeviceRole.OLT, azimuthDeg = 0, wirelessRole = WirelessLinkRole.NONE,
                linkMedium = TowerLinkMedium.FIBER_TRUNK, heightMeters = 3.0
            ),
            TowerDevicePlacement(
                id = "plc_north_bh", companyId = compNoor, siteId = "site_tower_north", levelId = "lvl_north_2",
                nodeId = "node_north_router", deviceName = "Backhaul Master-Slave Dish",
                role = NocDeviceRole.BACKHAUL_LINK, azimuthDeg = 315, elevationDeg = 1,
                wirelessRole = WirelessLinkRole.SLAVE, peerNodeId = "node_core_sw",
                linkMedium = TowerLinkMedium.WIRELESS_PTP, frequencyMhz = 5825, channelWidthMhz = 80, heightMeters = 26.0
            ),
            TowerDevicePlacement(
                id = "plc_north_s2", companyId = compNoor, siteId = "site_tower_north", levelId = "lvl_north_2",
                sectorId = "sec_north_s2", deviceName = "Tower-North-S2 (140°)",
                role = NocDeviceRole.SECTOR_AP, azimuthDeg = 140, elevationDeg = -3,
                wirelessRole = WirelessLinkRole.AP, linkMedium = TowerLinkMedium.WIRELESS_PTMP,
                frequencyMhz = 5540, channelWidthMhz = 40, heightMeters = 28.0
            )
        )

        val initialRca = RootCauseAnalyzer.evaluate(
            sites = sites,
            sectors = sectors,
            nodes = nodes,
            tunnels = tunnels,
            subscribers = emptyList(),
            sessions = sessions,
            existingOutages = emptyList(),
            nowMillis = now,
            olts = olts,
            ponPorts = ponPorts,
            splitters = splitters,
            distributionBoxes = distributionBoxes,
            onus = onus
        )

        return NocSnapshot(
            sites = sites,
            sectors = sectors,
            nodes = initialRca.evaluatedNodes,
            sessions = sessions,
            telemetryHistory = history,
            outages = initialRca.detectedOutages,
            tunnels = tunnels,
            syntheticBannerEnabled = true,
            lastEngineSweepMillis = now,
            olts = olts,
            ponPorts = ponPorts,
            splitters = splitters,
            distributionBoxes = distributionBoxes,
            boxPorts = boxPorts,
            onus = onus,
            opticalReadings = opticalHistory,
            towerLevels = towerLevels,
            towerPlacements = towerPlacements
        )
    }

    fun resyncWithErp(subscribers: List<Subscriber>, networkDevices: List<NetworkDevice>) {
        cachedSubscribers = subscribers
        val devById = networkDevices.associateBy { it.id }
        _state.update { snap ->
            val syncedNodes = snap.nodes.map { node ->
                val linked = node.linkedNetworkDeviceId?.let { devById[it] }
                if (linked != null) {
                    node.copy(
                        rawReachable = linked.online,
                        signalDbm = linked.signalDbm.toInt(),
                        ccqPercent = linked.ccqPercent.toInt(),
                        opticalRxDbm = linked.opticalRxDbm,
                        temperatureC = linked.temperatureC
                    )
                } else node
            }
            recomputeRcaAndSessions(snap.copy(nodes = syncedNodes), subscribers, networkDevices)
        }
    }

    private fun recomputeRcaAndSessions(
        snap: NocSnapshot,
        subscribers: List<Subscriber> = cachedSubscribers,
        networkDevices: List<NetworkDevice> = emptyList()
    ): NocSnapshot {
        val now = System.currentTimeMillis()
        val associations = SubscriberAssociationEngine.reconcile(
            companyId = "",
            subscribers = subscribers,
            bindings = snap.subscriberBindings,
            sites = snap.sites,
            sectors = snap.sectors,
            nodes = snap.nodes,
            networkDevices = networkDevices,
            sessions = snap.sessions,
            olts = snap.olts,
            ponPorts = snap.ponPorts,
            boxes = snap.distributionBoxes,
            boxPorts = snap.boxPorts,
            onus = snap.onus
        )
        val rca = RootCauseAnalyzer.evaluate(
            sites = snap.sites,
            sectors = snap.sectors,
            nodes = snap.nodes,
            tunnels = snap.tunnels,
            subscribers = subscribers,
            sessions = snap.sessions,
            existingOutages = snap.outages,
            nowMillis = now,
            olts = snap.olts,
            ponPorts = snap.ponPorts,
            splitters = snap.splitters,
            distributionBoxes = snap.distributionBoxes,
            onus = snap.onus,
            subscriberAssociations = associations
        )
        val sweptSessions = AccountingAndCounterEngine.sweepSessions(
            sessions = snap.sessions,
            subscribers = subscribers,
            nodes = rca.evaluatedNodes,
            nowMillis = now
        )
        return snap.copy(
            nodes = rca.evaluatedNodes,
            outages = rca.detectedOutages,
            sessions = sweptSessions,
            subscriberAssociations = associations,
            lastEngineSweepMillis = now
        )
    }

    fun togglePonPortFault(ponPortId: String) {
        _state.update { snap ->
            val nextPons = snap.ponPorts.map {
                if (it.id == ponPortId) it.copy(operUp = !it.operUp) else it
            }
            recomputeRcaAndSessions(snap.copy(ponPorts = nextPons))
        }
    }

    fun toggleDistributionBoxFault(boxId: String) {
        _state.update { snap ->
            val nextBoxes = snap.distributionBoxes.map {
                if (it.id == boxId) {
                    val nextStatus = if (it.operStatus == DistributionBoxStatus.FAULT) DistributionBoxStatus.OK else DistributionBoxStatus.FAULT
                    it.copy(operStatus = nextStatus)
                } else it
            }
            recomputeRcaAndSessions(snap.copy(distributionBoxes = nextBoxes))
        }
    }

    fun saveIncidentLink(link: IncidentLinkRecord) {
        _state.update { snap ->
            snap.copy(
                incidentLinks = listOf(link) + snap.incidentLinks.filterNot { it.id == link.id },
                outages = snap.outages.map { o ->
                    if (o.id == link.outageId && !link.notificationId.isNullOrBlank()) {
                        o.copy(notificationIds = (o.notificationIds + link.notificationId).distinct())
                    } else o
                }
            )
        }
    }

    fun toggleNodeOutage(nodeId: String) {
        _state.update { snap ->
            val updatedNodes = snap.nodes.map { n ->
                if (n.id == nodeId) n.copy(rawReachable = !n.rawReachable) else n
            }
            recomputeRcaAndSessions(snap.copy(nodes = updatedNodes))
        }
    }

    fun toggleSitePowerOutage(siteId: String) {
        _state.update { snap ->
            val updatedSites = snap.sites.map { s ->
                if (s.id != siteId) s
                else if (!s.gridPowerOn && s.upsBatteryPct <= 0) {
                    s.copy(gridPowerOn = true, upsBatteryPct = 95, upsRuntimeMin = 160)
                } else {
                    s.copy(gridPowerOn = false, upsBatteryPct = 0, upsRuntimeMin = 0)
                }
            }
            recomputeRcaAndSessions(snap.copy(sites = updatedSites))
        }
    }

    fun toggleTunnelDisconnect(siteId: String) {
        _state.update { snap ->
            val updatedTunnels = snap.tunnels.map { t ->
                if (t.siteId != siteId) t
                else t.copy(status = if (t.status == TunnelStatus.DISCONNECTED) TunnelStatus.CONNECTED else TunnelStatus.DISCONNECTED)
            }
            val updatedSites = snap.sites.map { s ->
                if (s.id != siteId) s
                else s.copy(agentStatus = updatedTunnels.firstOrNull { it.siteId == siteId }?.status ?: s.agentStatus)
            }
            recomputeRcaAndSessions(snap.copy(tunnels = updatedTunnels, sites = updatedSites))
        }
    }

    fun simulateCounterReset(sessionId: String): String {
        var msg = ""
        _state.update { snap ->
            val nextSessions = snap.sessions.map { sess ->
                if (sess.sessionId != sessionId) sess
                else {
                    // Simulate router reboot: counter resets down to 450 MB from multi-GB
                    val update = RadiusInterimUpdate(
                        acctSessionId = sess.sessionId,
                        acctUniqueId = sess.acctUniqueId,
                        interimSeq = sess.lastInterimSeq + 1L,
                        rawInOctets = 450_000_000L,
                        rawOutOctets = 95_000_000L,
                        uptimeSeconds = 180L
                    )
                    val updated = AccountingAndCounterEngine.applyInterimUpdate(sess, update)
                    msg = "تمت معالجة إعادة تصفير العداد لـ ${sess.username} دون فقدان أو قيم سالبة (+450 MB)"
                    updated
                }
            }
            snap.copy(sessions = nextSessions)
        }
        return msg.ifBlank { "تم تنفيذ اختبار تصفير العداد" }
    }

    fun simulateDuplicateInterim(sessionId: String): String {
        var msg = ""
        _state.update { snap ->
            val nextSessions = snap.sessions.map { sess ->
                if (sess.sessionId != sessionId) sess
                else {
                    val duplicatePacket = RadiusInterimUpdate(
                        acctSessionId = sess.sessionId,
                        acctUniqueId = sess.acctUniqueId,
                        interimSeq = sess.lastInterimSeq, // same seq!
                        rawInOctets = sess.rawInOctets + 500_000_000L,
                        rawOutOctets = sess.rawOutOctets + 100_000_000L,
                        uptimeSeconds = sess.uptimeSeconds
                    )
                    val updated = AccountingAndCounterEngine.applyInterimUpdate(sess, duplicatePacket)
                    msg = "تم تجاهل حزمة RADIUS المكررة (Seq #${sess.lastInterimSeq}) ومنع الاحتساب المزدوج"
                    updated
                }
            }
            snap.copy(sessions = nextSessions)
        }
        return msg.ifBlank { "تم فحص منع التكرار" }
    }

    fun simulateStaleSession(sessionId: String): String {
        _state.update { snap ->
            val staleTime = System.currentTimeMillis() - (AccountingAndCounterEngine.DEFAULT_STALE_TIMEOUT_MS + 60_000L)
            val nextSessions = snap.sessions.map { s ->
                if (s.sessionId == sessionId) s.copy(lastInterimMillis = staleTime) else s
            }
            recomputeRcaAndSessions(snap.copy(sessions = nextSessions))
        }
        return "تم رصد تأخر تحديث RADIUS وتحويل الجلسة إلى STALE"
    }

    fun acknowledgeOutage(outageId: String, actorName: String) {
        _state.update { snap ->
            snap.copy(
                outages = snap.outages.map {
                    if (it.id == outageId) it.copy(status = OutageStatus.ACKNOWLEDGED, acknowledgedBy = actorName) else it
                }
            )
        }
    }

    fun resolveOutage(outageId: String) {
        _state.update { snap ->
            val target = snap.outages.firstOrNull { it.id == outageId }
            val nextNodes = if (target != null) {
                snap.nodes.map { n ->
                    if (n.id == target.rootNodeId) n.copy(
                        rawReachable = true,
                        signalDbm = if (n.signalDbm <= -78) -62 else n.signalDbm,
                        ccqPercent = if (n.ccqPercent <= 72) 92 else n.ccqPercent,
                        packetLossPct = 0.0,
                        latencyMs = 8L
                    ) else n
                }
            } else snap.nodes
            val nextTunnels = if (target != null) {
                snap.tunnels.map { t ->
                    if (t.id == target.rootNodeId) t.copy(status = TunnelStatus.CONNECTED) else t
                }
            } else snap.tunnels
            val nextOutages = snap.outages.map {
                if (it.id == outageId) it.copy(status = OutageStatus.RESOLVED, resolvedAtMillis = System.currentTimeMillis()) else it
            }
            recomputeRcaAndSessions(snap.copy(nodes = nextNodes, tunnels = nextTunnels, outages = nextOutages))
        }
    }

    fun saveOutage(outage: NocOutage) {
        _state.update { snap ->
            val next = snap.outages.filterNot { it.id == outage.id } + outage
            snap.copy(outages = next)
        }
    }

    fun linkOutageTask(outageId: String, taskId: String) {
        _state.update { snap ->
            snap.copy(
                outages = snap.outages.map {
                    if (it.id == outageId) it.copy(linkedTaskId = taskId, status = OutageStatus.INVESTIGATING) else it
                }
            )
        }
    }

    fun addSite(companyId: String, name: String, code: String, area: String) {
        val siteId = "site_${UUID.randomUUID().toString().take(8)}"
        val site = NocSite(
            id = siteId,
            companyId = companyId,
            name = name.trim(),
            code = code.trim().uppercase(),
            area = area.trim(),
            agentStatus = TunnelStatus.UNCONFIGURED,
            telemetrySource = TelemetrySource.SYNTHETIC_DEMO
        )
        _state.update { snap -> snap.copy(sites = snap.sites + site) }
    }

    fun addSector(companyId: String, siteId: String, name: String, tech: SectorTechnology, azimuth: Int, freqMhz: Int) {
        val sec = NocSector(
            id = "sec_${UUID.randomUUID().toString().take(8)}",
            companyId = companyId,
            siteId = siteId,
            name = name.trim(),
            technology = tech,
            azimuthDeg = azimuth,
            frequencyMhz = freqMhz
        )
        _state.update { snap -> snap.copy(sectors = snap.sectors + sec) }
    }

    suspend fun probeNodeLan(node: NocNode): String {
        val res = NetworkProbeHelper.probeHost(node.ipAddress)
        _state.update { snap ->
            val updatedNodes = snap.nodes.map {
                if (it.id == node.id) it.copy(
                    rawReachable = res.reachable,
                    latencyMs = res.latencyMs.coerceAtLeast(1L),
                    telemetrySource = TelemetrySource.LAN_ICMP_TCP,
                    lastPollMillis = System.currentTimeMillis()
                ) else it
            }
            recomputeRcaAndSessions(snap.copy(nodes = updatedNodes, routerOsProbeLog = "${node.name}: ${res.detail}"))
        }
        return res.detail
    }

    suspend fun probeMikroTikReadOnly(
        host: String,
        port: Int,
        useHttps: Boolean,
        username: String,
        password: String
    ): String {
        val res = MikroTikRouterOsClient.probeSystemResourceReadOnly(host, port, useHttps, username, password)
        val logMsg = buildString {
            append(res.summary)
            if (!res.rawExcerpt.isNullOrBlank()) {
                append("\n")
                append(res.rawExcerpt)
            }
        }
        _state.update { it.copy(routerOsProbeLog = logMsg) }
        return res.summary
    }

    fun resetSyntheticDemo() {
        _state.value = createInitialSeed()
        resyncWithErp(cachedSubscribers, emptyList())
    }
}
