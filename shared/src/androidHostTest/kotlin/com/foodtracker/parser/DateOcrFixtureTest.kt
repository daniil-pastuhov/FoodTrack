package com.foodtracker.parser

import com.foodtracker.viewmodel.DATE_VOTE_REPEAT_MILLIS
import com.foodtracker.viewmodel.DATE_VOTE_WINDOW_MILLIS
import com.foodtracker.viewmodel.DateReadVote
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * Reading a printed date against the shared table, shared/src/androidHostTest/fixtures/date_ocr.json:
 * what one frame's lines read ([DateOcrParser]) and what the cross-frame vote accepts
 * ([DateReadVote]). iOS runs the same table against its port.
 */
class DateOcrFixtureTest {

    private val root: JsonObject by lazy {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        var file: File? = null
        while (dir != null && file == null) {
            file = listOf("shared/src/androidHostTest/fixtures/date_ocr.json", "src/androidHostTest/fixtures/date_ocr.json")
                .map { File(dir, it) }.firstOrNull { it.isFile }
            dir = dir.parentFile
        }
        Json.parseToJsonElement((file ?: fail("date_ocr.json not found")).readText()).jsonObject
    }

    private val referenceYear get() = root.getValue("referenceYear").jsonPrimitive.int

    private fun lines(case: JsonObject) = case.getValue("lines").jsonArray.map { it.jsonPrimitive.content }

    @Test
    fun constantsAreTheFixture() {
        assertEquals(root.getValue("minConfidence").jsonPrimitive.double.toFloat(), DateOcrParser.MIN_CONFIDENCE)
        val vote = root.getValue("vote").jsonObject
        assertEquals(vote.getValue("windowMillis").jsonPrimitive.long, DATE_VOTE_WINDOW_MILLIS)
        assertEquals(vote.getValue("repeatMillis").jsonPrimitive.long, DATE_VOTE_REPEAT_MILLIS)
        assertEquals(vote.getValue("singleFrameConfidence").jsonPrimitive.double.toFloat(), DateOcrParser.SINGLE_FRAME_CONFIDENCE)
    }

    @Test
    fun everyFrameReadsItsDate() {
        val failures = mutableListOf<String>()
        for (element in root.getValue("parse").jsonArray) {
            val case = element.jsonObject
            val result = DateOcrParser.parseBestDate(lines(case), referenceYear)
                ?.takeIf { it.confidence >= DateOcrParser.MIN_CONFIDENCE }
            val expected = case["date"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content
            val expectedConfidence = case["confidence"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.double
            val confidenceOk = expectedConfidence == null || result == null ||
                kotlin.math.abs(result.confidence - expectedConfidence) < 0.001
            if (result?.date?.toString() != expected || !confidenceOk) {
                failures += "${lines(case)}: expected $expected ($expectedConfidence), got ${result?.date} (${result?.confidence}) - ${case["note"]?.jsonPrimitive?.content}"
            }
        }
        assertEquals(emptyList(), failures, failures.joinToString("\n"))
    }

    @Test
    fun everyVoteAcceptsItsDates() {
        val failures = mutableListOf<String>()
        for (element in root.getValue("voteCases").jsonArray) {
            val case = element.jsonObject
            val vote = DateReadVote()
            val emitted = case.getValue("frames").jsonArray.mapNotNull { frameElement ->
                val frame = frameElement.jsonObject
                val at = frame.getValue("at").jsonPrimitive.long
                vote.add(DateOcrParser.parseCandidates(lines(frame), referenceYear), at)?.let { "$at ${it.date}" }
            }
            val expected = case.getValue("emits").jsonArray.map {
                val emit = it.jsonObject
                "${emit.getValue("at").jsonPrimitive.long} ${emit.getValue("date").jsonPrimitive.content}"
            }
            if (emitted != expected) failures += "${case.getValue("note").jsonPrimitive.content}: expected $expected, got $emitted"
        }
        assertEquals(emptyList(), failures, failures.joinToString("\n"))
    }
}
