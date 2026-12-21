package com.asmahood.sous.testing

import java.util.Locale
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/**
 * Sets the default [Locale] to [locale] for each test and puts the old one back after, for code
 * that reads the locale's first day of the week (Monday for [Locale.UK], Sunday for [Locale.US]).
 */
class LocaleRule(private val locale: Locale = Locale.UK) : TestWatcher() {
    private var saved: Locale? = null

    override fun starting(description: Description) {
        saved = Locale.getDefault()
        Locale.setDefault(locale)
    }

    override fun finished(description: Description) {
        saved?.let(Locale::setDefault)
    }
}
