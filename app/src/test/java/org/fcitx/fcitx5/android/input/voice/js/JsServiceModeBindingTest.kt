/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import org.fcitx.fcitx5.android.input.action.ButtonAction
import org.fcitx.fcitx5.android.input.action.JsServiceModeButtonAction
import org.fcitx.fcitx5.android.input.action.TextProcessingAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JsServiceModeBindingTest {
    @Test fun fullProviderServiceAndModeIdentitySurvivesTheCommandAndAction() {
        val target = JsServiceModeBinding.Target("js:translator", "text/translate:v1", "english")
        val command = requireNotNull(JsServiceModeBinding.encode(target.pluginId, target.serviceId, target.modeId))
        assertEquals("service.js%3Atranslator/text%2Ftranslate%3Av1/english", command)
        assertEquals(target, JsServiceModeBinding.decode(command))
        val action = ButtonAction.fromId(command) as JsServiceModeButtonAction
        assertEquals(target, action.target)
        assertEquals(command, action.id)
        assertTrue(action.hasLongPress)
    }

    @Test fun noncanonicalOrMalformedCommandsCannotSelectAnotherMode() {
        listOf(
            "service.translator/text.translate/english",
            "service.js:translator/text.translate/english",
            "service.js%3atranslator/text.translate/english",
            "service.js%3Atranslator/text.translate/english/extra",
            "service.js%3Atranslator//english",
            "service.js%3Atranslator/text.translate/English",
            "service.js%3Atranslator/text.translate/%65nglish",
            "service.js%3Atranslator/text.translate/%",
            "service.js%3Atranslator/text.translate/",
            "text_processing",
        ).forEach { assertNull(it, JsServiceModeBinding.decode(it)) }
        assertNull(JsServiceModeBinding.encode("translator", "text.translate", "english"))
        assertNull(JsServiceModeBinding.encode("js:bad id", "text.translate", "english"))
        assertNull(JsServiceModeBinding.encode("js:translator", " ", "english"))
        assertNull(JsServiceModeBinding.encode("js:translator", "text.translate", "English"))
    }

    @Test fun catalogChoicesKeepEqualLabelsBoundToTheirOwnProvidersAndServices() {
        val mode = JsServiceInputMode("english", "English")
        val first = descriptor("js:first", "text.translate", listOf(mode))
        val second = descriptor("js:second", "text.translate", listOf(mode))
        val otherService = descriptor("js:first", "text.rewrite", listOf(mode))
        val choices = JsServiceModeBinding.choices(listOf(second, first, otherService, first))
        assertEquals(setOf(
            JsServiceModeBinding.Target("js:first", "text.translate", "english"),
            JsServiceModeBinding.Target("js:second", "text.translate", "english"),
            JsServiceModeBinding.Target("js:first", "text.rewrite", "english"),
        ), choices.map { it.target }.toSet())
        assertEquals(3, choices.size)
        assertTrue(choices.all { it.label == "English · Provider" })
        assertTrue(choices.all { it.detail.contains(it.target.serviceId) })
        assertEquals(choices, JsServiceModeBinding.choices(listOf(first, otherService, second)))
    }

    @Test fun pickerDoesNotSynthesizeAbsentOrExplicitlyDisabledInputModes() {
        assertTrue(JsServiceModeBinding.choices(listOf(
            descriptor("js:absent", "text.translate", null),
            descriptor("js:disabled", "text.translate", emptyList()),
        )).isEmpty())
    }

    @Test fun genericEntryIsAvailableInBothSectionsAndTheActionResolver() {
        assertEquals(TextProcessingAction, ButtonAction.fromId("text_processing"))
        assertTrue(TextProcessingAction in ButtonAction.kawaiiBarActions)
        assertTrue(TextProcessingAction in ButtonAction.statusAreaActions)
        assertEquals(1, ButtonAction.allConfigurableActions.count { it.id == "text_processing" })
    }

    private fun descriptor(pluginId: String, serviceId: String, modes: List<JsServiceInputMode>?) =
        JsServiceDescriptor(pluginId, "Provider", serviceId, 1, "Translation", "", inputModes = modes)
}
