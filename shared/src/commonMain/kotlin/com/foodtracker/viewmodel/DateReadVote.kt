package com.foodtracker.viewmodel

import com.foodtracker.parser.DateOcrParser
import com.foodtracker.parser.DateOcrResult
import kotlinx.datetime.LocalDate

/** How far back the frames that vote for a printed date reach. */
const val DATE_VOTE_WINDOW_MILLIS = 1_500L

/** The same date is not accepted again sooner than this (the camera usually still sees it). */
const val DATE_VOTE_REPEAT_MILLIS = 2_000L

/**
 * Accepts a printed date only once the camera has read it in two frames within
 * [DATE_VOTE_WINDOW_MILLIS], or in one frame beside a keyword at
 * [DateOcrParser.SINGLE_FRAME_CONFIDENCE] or more (a clean "EXP 24.11.2026"); a single weak frame
 * never decides, since dot-matrix print is misread a different way in nearly every frame.
 * Candidates under [DateOcrParser.MIN_CONFIDENCE] don't vote.
 *
 * Of the dates that qualify, one read beside a keyword wins, then the one with more frames, then
 * the more confident, then the one seen first. Accepting a date starts the votes afresh, and the
 * same date is not accepted again within [DATE_VOTE_REPEAT_MILLIS]. What happens to an accepted
 * date is the scanner's business (Date mode, [BatchDateRead]'s windows and recent date), unchanged.
 * One rule on both platforms, checked against shared/src/androidHostTest/fixtures/date_ocr.json.
 * Not thread-safe: fed from the main thread, where text recognition delivers.
 */
class DateReadVote(
    private val windowMillis: Long = DATE_VOTE_WINDOW_MILLIS,
    private val repeatMillis: Long = DATE_VOTE_REPEAT_MILLIS
) {
    private class Frame(val atMillis: Long, val candidates: List<DateOcrResult>)

    private val frames = ArrayDeque<Frame>()
    private var lastAccepted: LocalDate? = null
    private var lastAcceptedAtMillis = 0L

    /** Adds one frame's candidates ([DateOcrParser.parseCandidates]; none is a frame that read no
     *  date) read at [nowMillis], and returns the date accepted with it, if any. */
    fun add(candidates: List<DateOcrResult>, nowMillis: Long): DateOcrResult? {
        while (frames.isNotEmpty() && nowMillis - frames.first().atMillis >= windowMillis) frames.removeFirst()
        val voting = candidates.filter { it.confidence >= DateOcrParser.MIN_CONFIDENCE }
            .groupBy { it.date }.values.map { same -> same.maxBy { it.confidence } }
        frames.addLast(Frame(nowMillis, voting))

        class Tally(var votes: Int, var best: DateOcrResult, var keyword: Boolean, var sure: Boolean)
        val tallies = LinkedHashMap<LocalDate, Tally>()
        for (frame in frames) {
            for (candidate in frame.candidates) {
                val sure = candidate.nearKeyword && candidate.confidence >= DateOcrParser.SINGLE_FRAME_CONFIDENCE
                val tally = tallies[candidate.date]
                if (tally == null) {
                    tallies[candidate.date] = Tally(1, candidate, candidate.nearKeyword, sure)
                } else {
                    tally.votes++
                    if (candidate.confidence > tally.best.confidence) tally.best = candidate
                    tally.keyword = tally.keyword || candidate.nearKeyword
                    tally.sure = tally.sure || sure
                }
            }
        }
        val chosen = tallies.values
            .filter { it.votes >= 2 || it.sure }
            .filterNot { it.best.date == lastAccepted && nowMillis - lastAcceptedAtMillis < repeatMillis }
            .sortedWith(
                compareByDescending<Tally> { it.keyword }
                    .thenByDescending { it.votes }
                    .thenByDescending { it.best.confidence }
            )
            .firstOrNull() ?: return null
        frames.clear()
        lastAccepted = chosen.best.date
        lastAcceptedAtMillis = nowMillis
        return chosen.best
    }
}
