package com.asmahood.sous.engine.importer

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class SourceUrlTest {

    @Test
    fun `a Chrome share gives its URL`() {
        SourceUrl.extract("Easy weeknight dal\nhttps://example.com/recipes/dal?id=4") shouldBe
            "https://example.com/recipes/dal?id=4"
    }

    @Test
    fun `the first of several URLs is used`() {
        SourceUrl.extract("See http://a.example/one and https://b.example/two") shouldBe "http://a.example/one"
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "Try this: https://example.com/dal.|https://example.com/dal",
            "(from https://example.com/dal)|https://example.com/dal",
            "Look! \"https://example.com/dal\", it is good|https://example.com/dal",
            "https://en.example.org/wiki/Pasta_(dish)|https://en.example.org/wiki/Pasta_(dish)",
            "[https://example.com/a]|https://example.com/a",
            "HTTPS://Example.com/Dal|HTTPS://Example.com/Dal",
            "<https://example.com/a>|https://example.com/a",
        ],
    )
    fun `trailing punctuation isn't part of the URL`(text: String, expected: String) {
        SourceUrl.extract(text) shouldBe expected
    }

    @Test
    fun `a share with no URL gives null`() {
        SourceUrl.extract("Grandma's lasagne, the one with the béchamel").shouldBeNull()
        SourceUrl.extract("").shouldBeNull()
        SourceUrl.extract("ftp://example.com/file and www.example.com").shouldBeNull()
    }

    @Test
    fun `a bare scheme is skipped for a later URL`() {
        SourceUrl.extract("https://. then https://example.com/x") shouldBe "https://example.com/x"
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "https://example.com/dal|https://example.com/dal",
            "HTTPS://EXAMPLE.COM/Dal|https://example.com/Dal",
            "http://example.com/dal|https://example.com/dal",
            "https://example.com/dal/|https://example.com/dal",
            "https://example.com/|https://example.com",
            "https://example.com|https://example.com",
            "https://example.com/dal#comments|https://example.com/dal",
            "https://example.com/dal?utm_source=x&utm_medium=y|https://example.com/dal",
            "https://example.com/dal?id=4&UTM_Campaign=z&fbclid=abc|https://example.com/dal?id=4",
            "https://example.com/dal?gclid=1&b=2&a=1|https://example.com/dal?b=2&a=1",
            "https://example.com/dal/?id=4#top|https://example.com/dal?id=4",
            "https://example.com/dal?|https://example.com/dal",
            "https://example.com:443/dal|https://example.com/dal",
            "http://example.com:80/dal|https://example.com/dal",
            "https://example.com:8443/dal|https://example.com:8443/dal",
            "https://www.example.com/dal|https://www.example.com/dal",
            "https://example.com/a%20b?q=x%26y|https://example.com/a%20b?q=x%26y",
            "https://user@example.com/dal|https://user@example.com/dal",
            "'  https://example.com/dal  '|https://example.com/dal",
        ],
    )
    fun `a URL is normalised`(url: String, expected: String) {
        SourceUrl.normalise(url) shouldBe expected
    }

    @Test
    fun `two links to the same page normalise the same`() {
        SourceUrl.normalise("http://Example.com/dal/?utm_source=share#step-3") shouldBe
            SourceUrl.normalise("https://example.com/dal")
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "not a url|not a url",
            "'  example.com/dal '|example.com/dal",
            "ftp://example.com/dal|ftp://example.com/dal",
            "https:opaque|https:opaque",
            "https://exa mple.com|https://exa mple.com",
            "https:///path-only|https:///path-only",
            "''|''",
        ],
    )
    fun `text that isn't an http URL comes back trimmed`(url: String, expected: String) {
        SourceUrl.normalise(url) shouldBe expected
    }

    @Test
    fun `neither helper throws`() = runTest {
        checkAll(500, Arb.string(0..200)) { s ->
            SourceUrl.extract(s)
            SourceUrl.normalise(s)
            SourceUrl.normalise("https://$s")
        }
    }
}
