package com.solanvpn.app.ui

data class NavPoint(
    val tab: Int,
    val page: String,
)

fun UiState.openDestination(page: String): UiState {
    if (page == "tabs" || page == this.page) {
        return copy(error = null)
    }
    return copy(
        backStack = backStack + NavPoint(tab, this.page),
        page = page,
        error = null,
        newsDetailId = 0L,
        expandedCountry = if (page == "tabs") expandedCountry else "",
    )
}

fun UiState.selectDestinationTab(tab: Int): UiState {
    return copy(
        tab = tab,
        page = "tabs",
        backStack = emptyList(),
        expandedCountry = "",
        newsDetailId = 0L,
        focusNewsId = 0L,
        openTicketId = 0L,
        error = null,
    )
}

fun UiState.openNewsDetail(id: Long): UiState {
    val base = if (page == "news") this else openDestination("news")
    return base.copy(newsDetailId = id, focusNewsId = id, error = null)
}

fun UiState.stepBack(): UiState? {
    if (guideOpen) {
        return if (guideStep > 0) copy(guideStep = guideStep - 1) else copy(guideOpen = false, guideStep = 0, guideSeen = true)
    }
    if (boot == Boot.Login) {
        if (apiOpen && apiBase.isNotBlank()) return copy(apiOpen = false)
        if (referralOpen) return copy(referralOpen = false)
        if (showPassword) return copy(showPassword = false)
        if (error != null || info != null) return copy(error = null, info = null)
        return null
    }
    if (boot != Boot.App) return null
    if (newsDetailId > 0L) return copy(newsDetailId = 0L, focusNewsId = 0L)
    if (page == "support" && openTicketId > 0L) return copy(openTicketId = 0L)
    if (page == "tabs" && tab == 2 && expandedCountry.isNotBlank()) return copy(expandedCountry = "")
    if (error != null || info != null) return copy(error = null, info = null)
    if (backStack.isNotEmpty()) {
        val previous = backStack.last()
        return copy(
            backStack = backStack.dropLast(1),
            tab = previous.tab,
            page = previous.page,
            newsDetailId = 0L,
            expandedCountry = "",
        )
    }
    if (page != "tabs") {
        return copy(page = "tabs", newsDetailId = 0L, expandedCountry = "")
    }
    if (tab != 0) {
        return copy(tab = 0, page = "tabs", backStack = emptyList(), expandedCountry = "", newsDetailId = 0L)
    }
    return null
}
