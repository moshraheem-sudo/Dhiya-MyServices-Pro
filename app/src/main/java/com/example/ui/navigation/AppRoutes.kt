package com.example.ui.navigation

object AppRoutes {
    const val DASHBOARD = "dashboard"
    const val SUBSCRIBERS = "subscribers"
    const val DEVICES = "devices"
    const val MORE = "more"

    const val PACKAGES_CARDS = "packages_cards"
    const val FINANCE = "finance"
    const val SALES_INVENTORY = "sales_inventory"
    const val TEAM_FIELD = "team_field"
    const val REPORTS = "reports"
    const val PORTAL_MESSAGING = "portal_messaging"
    const val NOTIFICATIONS = "notifications"
    const val AI_ASSISTANT = "ai_assistant"
    const val COMPANIES_ACCOUNT = "companies_account"
    const val SETTINGS = "settings"
    const val CPE_CREDENTIALS = "cpe_credentials"
    const val REMOTE_MAPPINGS = "remote_mappings"
    const val ACTIVATION_REQUESTS = "activation_requests"
    const val RECEIPT_ARCHIVE = "receipt_archive"
    const val FREE_USERS = "free_users"
    const val NOC = "noc"
    const val FIBER_MANAGEMENT = "fiber_management"
    const val TOWER_BUILDER = "tower_builder"
    const val NOC_INTELLIGENCE = "noc_intelligence"
    const val SUBSCRIBER_WORKSPACE = "subscriber_workspace/{subscriberId}"

    fun subscriberWorkspace(subscriberId: String): String = "subscriber_workspace/$subscriberId"
}
