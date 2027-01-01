package com.garfiec.librechat.shared.engine

import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.data.datastore.ThemeDataStore
import com.garfiec.librechat.core.data.datastore.ThemeMode
import com.garfiec.librechat.core.data.engine.ConversationReads
import com.garfiec.librechat.core.data.engine.SessionKindStore
import com.garfiec.librechat.feature.tasks.share.PendingShare
import com.garfiec.librechat.feature.tasks.share.ShareIntake
import com.garfiec.librechat.feature.tasks.util.StagedAttachment
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/** La déconnexion : le partage en attente part avec la personne qui se déconnecte (S1, 04/12/2026). */
@OptIn(ExperimentalCoroutinesApi::class)
class EngineShellSignOutTest {

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `signing out drops the share waiting for its conversation`() {
        val intake = ShareIntake()
        val vm = viewModelWith(intake)
        intake.offer(
            PendingShare(
                attachments = listOf(StagedAttachment(id = "p1", mime = "image/jpeg", filename = "recu.jpg", bytes = byteArrayOf(1))),
                text = "à classer",
            ),
        )
        assertThat(vm.pendingShare.value).isNotNull()

        vm.signOut()

        assertThat(intake.pending.value).isNull()
        assertThat(vm.pendingShare.value).isNull()
        assertThat(vm.signedIn.value).isFalse()
    }

    private fun viewModelWith(intake: ShareIntake): EngineShellViewModel {
        val theme = mockk<ThemeDataStore>()
        every { theme.themeMode } returns emptyFlow<ThemeMode>()
        every { theme.initialThemeMode } returns ThemeMode.SYSTEM

        val settings = mockk<SettingsDataStore>()
        every { settings.attentionSound } returns emptyFlow()
        every { settings.urgentAlerts } returns emptyFlow()
        every { settings.localDictation } returns emptyFlow()
        every { settings.chatFontSize } returns emptyFlow()
        every { settings.selectedLanguage } returns emptyFlow()
        every { settings.defaultChatModel } returns emptyFlow()
        every { settings.initialSelectedLanguage } returns "system"

        return EngineShellViewModel(
            settings = null,
            tokens = null,
            portalSignOut = null,
            repository = null,
            kinds = mockk<SessionKindStore>(relaxed = true),
            reads = mockk<ConversationReads>(relaxed = true),
            themeDataStore = theme,
            settingsDataStore = settings,
            shareIntake = intake,
        )
    }
}
