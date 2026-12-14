package io.github.wufei.yiqi.desktop

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Phase3DesignTokensContrastTest {

    private fun assertContrast(
        fg: Color,
        bg: Color,
        minRatio: Double,
        label: String,
    ) {
        val ratio = WcagContrast.contrastRatio(fg, bg)
        assertTrue(
            ratio >= minRatio,
            "$label contrast ${"%.2f".format(ratio)} < ${"%.2f".format(minRatio)}",
        )
    }

    private fun surfaces(dark: Boolean): List<Pair<String, Color>> = listOf(
        "card" to Pal.cardColor(dark),
        "canvas" to Pal.canvasColor(dark),
        "sidebar" to Pal.sidebarColor(dark),
    )

    @Test
    fun eightAccentPresetsPassWcagInLightAndDark() {
        val savedIndex = Pal.accentIndex
        val savedAccent = Pal.accent
        try {
            for (index in 0..Pal.accentPresets.lastIndex) {
                for (dark in listOf(false, true)) {
                    Pal.applyAccent(index, dark)
                    val scheme = Pal.colorScheme(dark)
                    val name = "${Pal.accentNames[index]}/${if (dark) "dark" else "light"}"

                    assertContrast(scheme.onPrimary, scheme.primary, 4.5, "$name onPrimary on primary")
                    assertContrast(scheme.onPrimaryContainer, scheme.primaryContainer, 4.8, "$name onPrimaryContainer on primaryContainer")

                    for ((surfaceName, surface) in surfaces(dark)) {
                        assertContrast(scheme.primary, surface, 4.5, "$name primary on $surfaceName")
                        assertContrast(scheme.onSurface, surface, 4.5, "$name onSurface on $surfaceName")
                        assertContrast(scheme.onSurfaceVariant, surface, 4.5, "$name onSurfaceVariant on $surfaceName")
                        assertContrast(scheme.outline, surface, 4.5, "$name outline on $surfaceName")
                        assertContrast(scheme.error, surface, 4.5, "$name error on $surfaceName")
                    }

                    assertContrast(
                        Pal.safeAccentText(dark, Pal.cardColor(dark)),
                        Pal.cardColor(dark),
                        4.6,
                        "$name safeAccentText on card",
                    )
                    assertContrast(
                        Pal.safeAccentText(dark, Pal.sidebarColor(dark)),
                        Pal.sidebarColor(dark),
                        4.6,
                        "$name safeAccentText on sidebar",
                    )
                }
            }
        } finally {
            Pal.accentIndex = savedIndex
            Pal.accent = savedAccent
        }
    }

    @Test
    fun semanticStatusAndPriorityColorsPassInLightAndDark() {
        for (dark in listOf(false, true)) {
            val mode = if (dark) "dark" else "light"
            val surfaces = surfaces(dark)
            for ((surfaceName, surface) in surfaces) {
                assertContrast(Pal.dangerColor(dark), surface, 4.5, "$mode danger on $surfaceName")
                assertContrast(Pal.successColor(dark), surface, 4.5, "$mode success on $surfaceName")
                assertContrast(Pal.todayTimeColor(dark), surface, 4.5, "$mode todayTime on $surfaceName")
            }
            assertContrast(
                Pal.selectedTextColor(dark),
                Pal.selectedBgColor(dark),
                4.5,
                "$mode selectedText on selectedBg",
            )
            for (p in listOf(3L, 2L, 0L)) {
                val fg = Pal.priorityColor(p, dark)
                assertEquals(fg, Pal.priorityRing(p, dark), "$mode priorityRing should delegate to priorityColor")
                for ((surfaceName, surface) in surfaces) {
                    assertContrast(fg, surface, 4.5, "$mode priority=$p on $surfaceName")
                }
                assertContrast(
                    fg,
                    Pal.prioritySoftBg(p, dark),
                    4.5,
                    "$mode priority=$p on prioritySoftBg",
                )
            }
        }
        // 浅色向后兼容 priority(p) 语义色同样达标
        for (p in listOf(3L, 2L, 0L)) {
            for ((surfaceName, surface) in surfaces(false)) {
                assertContrast(Pal.priority(p), surface, 4.5, "light priority($p) on $surfaceName")
            }
        }
    }

    @Test
    fun candyFourDomainsPassInLightAndDark() {
        for (kind in DomainKind.entries) {
            for (dark in listOf(false, true)) {
                val mode = "${kind.name}/${if (dark) "dark" else "light"}"
                val ink = Candy.ink(kind, dark)
                assertContrast(ink, Candy.soft(kind, dark), 4.5, "$mode ink on soft")
                for ((surfaceName, surface) in surfaces(dark)) {
                    assertContrast(ink, surface, 4.5, "$mode ink on $surfaceName")
                    assertContrast(Candy.iconTint(kind, dark), surface, 3.1, "$mode iconTint on $surfaceName")
                }
                assertContrast(
                    Candy.badgeInk(kind, dark),
                    Candy.badgeBg(kind, dark),
                    4.5,
                    "$mode badgeInk on badgeBg",
                )
            }
        }
    }

    @Test
    fun onAccentCoversAllPaletteColors() {
        val all = Pal.accentPresets + Pal.accentPresetsDark + Pal.listColors
        for (c in all) {
            assertContrast(Pal.onAccent(c), c, 4.5, "onAccent for ${c.value.toString(16)}")
        }
    }

    @Test
    fun projectTextTintAndGraphCanvasTokensAreSafe() {
        val softByDomain = listOf(
            DomainKind.IDEA to Candy.soft(DomainKind.IDEA, false),
            DomainKind.TASK to Candy.soft(DomainKind.TASK, false),
            DomainKind.NOTE to Candy.soft(DomainKind.NOTE, false),
        )
        for (dark in listOf(false, true)) {
            assertEquals(Pal.canvasColor(dark), Pal.graphCanvasColor(dark))
            for (c in Pal.listColors + Pal.accentPresets) {
                val card = Pal.cardColor(dark)
                assertContrast(Pal.projectTextTint(c, dark), card, 4.5, "projectTextTint $c on card")
                assertContrast(Pal.projectTextTint(c, dark), Pal.canvasColor(dark), 4.5, "projectTextTint $c on canvas")
            }
            if (!dark) {
                for ((kind, soft) in softByDomain) {
                    val tint = Pal.projectTextTint(Candy.main(kind), false, soft)
                    assertContrast(tint, soft, 4.5, "projectTextTint $kind on soft")
                    assertContrast(tint, Pal.cardColor(false), 4.5, "projectTextTint $kind on card")
                }
            }
        }
    }

    @Test
    fun wcagContrastEngineMathMatchesSpecification() {
        assertEquals(0.0, WcagContrast.relativeLuminance(Color.Black), 1e-6)
        assertEquals(1.0, WcagContrast.relativeLuminance(Color.White), 1e-6)
        val bw = WcagContrast.contrastRatio(Color.Black, Color.White)
        assertEquals(21.0, bw, 0.01)
        val wb = WcagContrast.contrastRatio(Color.White, Color.Black)
        assertEquals(bw, wb, 1e-9)

        val composed = WcagContrast.compositeOver(Color(1f, 1f, 1f, 0.5f), Color.Black)
        assertEquals(1f, composed.alpha)
        assertEquals(0.5f, composed.red, 0.01f)
        assertEquals(0.5f, composed.green, 0.01f)
        assertEquals(0.5f, composed.blue, 0.01f)

        val safe = WcagContrast.ensureContrast(Pal.accentPresets[0], Pal.sidebar, 4.6, preferDarken = true)
        assertContrast(safe, Pal.sidebar, 4.6, "ensureContrast darken")
        assertTrue(WcagContrast.relativeLuminance(safe) <= WcagContrast.relativeLuminance(Pal.accentPresets[0]))

        val elevated = WcagContrast.ensureContrast(Color(0xFF151515), Pal.cardDark, 4.6, preferDarken = false)
        assertContrast(elevated, Pal.cardDark, 4.6, "ensureContrast lighten")

        assertEquals(Color.White, WcagContrast.bestOnColor(Color(0xFF0B658D)))
        assertEquals(Color(0xFF10100E), WcagContrast.bestOnColor(Color(0xFF38BDF8)))
    }

    @Test
    fun designTokensTypographyRadiiSpacingAndDensityAreWithinSpec() {
        val fonts = listOf(
            DesignTokens.pageTitle,
            DesignTokens.sectionTitle,
            DesignTokens.taskTitle,
            DesignTokens.body,
            DesignTokens.caption,
        )
        for (font in fonts) assertTrue(font.value >= 12f, "font ${font.value}sp must be >= 12sp")
        assertTrue(DesignTokens.pageTitle.value in 22f..24f)
        assertTrue(DesignTokens.sectionTitle.value in 15f..17f)
        assertTrue(DesignTokens.taskTitle.value in 14f..15f)
        assertTrue(DesignTokens.body.value in 13f..14f)
        assertTrue(DesignTokens.caption.value in 12f..13f)

        assertTrue(DesignTokens.button.value in 8f..12f)
        assertTrue(DesignTokens.card.value in 8f..12f)
        assertTrue(DesignTokens.panel.value in 12f..16f)
        assertTrue(DesignTokens.chip.value in 8f..12f)
        assertTrue(DesignTokens.pill.value >= 999f)

        assertTrue(DesignTokens.pagePaddingH.value in 16f..24f)
        assertTrue(DesignTokens.pagePaddingV.value in 16f..24f)
        assertTrue(DesignTokens.sectionGap.value in 8f..12f)
        assertTrue(DesignTokens.itemGap.value in 8f..12f)

        assertTrue(DesignTokens.comfortableRowMinHeight.value in 52f..60f)
        assertTrue(DesignTokens.compactRowMinHeight.value in 38f..44f)

        assertEquals(DesignTokens.panel, Pal.radiusCard)
        assertEquals(DesignTokens.card, Pal.radiusCardSmall)
        assertEquals(DesignTokens.chip, Pal.radiusChip)
        assertEquals(DesignTokens.pill, Pal.radiusCapsule)

        assertTrue(DesignTokens.SIDEBAR_DEFAULT_WIDE_DP in DesignTokens.SIDEBAR_MIN_DP..DesignTokens.SIDEBAR_MAX_DP)
        assertTrue(DesignTokens.SIDEBAR_DEFAULT_MEDIUM_DP in DesignTokens.SIDEBAR_MIN_DP..DesignTokens.SIDEBAR_MAX_DP)
        assertEquals(64f, DesignTokens.SIDEBAR_COMPACT_DP)
        assertTrue(DesignTokens.DRAWER_DEFAULT_WIDE_DP in DesignTokens.DRAWER_MIN_DP..DesignTokens.DRAWER_MAX_DP)
        assertTrue(DesignTokens.DRAWER_DEFAULT_MEDIUM_DP in DesignTokens.DRAWER_MIN_DP..DesignTokens.DRAWER_MAX_DP)
        assertEquals(520f, DesignTokens.MAIN_CONTENT_MIN_DOCKED_DP)
    }

    @Test
    fun taskListDensitySerializationAndFallback() {
        assertEquals(TaskListDensity.COMFORTABLE, TaskListDensity.fromPref(null))
        assertEquals(TaskListDensity.COMFORTABLE, TaskListDensity.fromPref(""))
        assertEquals(TaskListDensity.COMFORTABLE, TaskListDensity.fromPref("unknown"))
        assertEquals(TaskListDensity.COMFORTABLE, TaskListDensity.fromPref(TaskListDensity.COMFORTABLE.prefKey))
        assertEquals(TaskListDensity.COMPACT, TaskListDensity.fromPref(TaskListDensity.COMPACT.prefKey))
        assertEquals("comfortable", TaskListDensity.COMFORTABLE.prefKey)
        assertEquals("compact", TaskListDensity.COMPACT.prefKey)
        assertEquals("舒适", TaskListDensity.COMFORTABLE.label)
        assertEquals("紧凑", TaskListDensity.COMPACT.label)
    }
}
