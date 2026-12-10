package vn.tp.yue.ui

import vn.tp.yue.R

/**
 * 6 curated, zero-bloat modern browser UI layout presets selectable live in Settings:
 * Yue UI (Default), Via Classic, Chrome Modern, Brave Compact, Firefox Clean, Vivaldi Tabs.
 */
enum class BrowserLayoutPreset(
    val id: Int,
    val titleRes: Int,
    val toolbarAtBottom: Boolean,
    val hasDualNavBar: Boolean,
    val hasTabStrip: Boolean,
    val floatingPill: Boolean
) {
    TICH_PHONG_ZEN(5, R.string.layout_tp_zen, toolbarAtBottom = true, hasDualNavBar = false, hasTabStrip = false, floatingPill = true),
    VIA_CLASSIC(0, R.string.layout_via_classic, toolbarAtBottom = true, hasDualNavBar = false, hasTabStrip = false, floatingPill = false),
    CHROME_MODERN(1, R.string.layout_chrome_modern, toolbarAtBottom = false, hasDualNavBar = false, hasTabStrip = false, floatingPill = false),
    BRAVE_COMPACT(2, R.string.layout_brave_compact, toolbarAtBottom = false, hasDualNavBar = true, hasTabStrip = false, floatingPill = false),
    FIREFOX_CLEAN(3, R.string.layout_firefox_clean, toolbarAtBottom = true, hasDualNavBar = false, hasTabStrip = false, floatingPill = false),
    VIVALDI_TABS(4, R.string.layout_vivaldi_tabs, toolbarAtBottom = false, hasDualNavBar = false, hasTabStrip = true, floatingPill = false);

    companion object {
        val DEFAULT: BrowserLayoutPreset = TICH_PHONG_ZEN
        fun fromId(id: Int): BrowserLayoutPreset = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}
