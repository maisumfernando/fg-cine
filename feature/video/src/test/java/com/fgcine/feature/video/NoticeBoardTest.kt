package com.fgcine.feature.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NoticeBoardTest {
    private val board = NoticeBoard()

    @Test
    fun aNewInformationTakesThePlaceOfTheOldOne() {
        board.post(Notice("um"))
        assertEquals("dois", board.post(Notice("dois"))?.text)
        assertNull(board.dismiss(checkNotNull(board.current).id))
    }

    @Test
    fun aProblemStaysInFrontUntilItIsRead() {
        val problem = checkNotNull(board.post(Notice("quebrou", NoticeKind.WARN, sticky = true)))
        assertEquals("quebrou", board.post(Notice("só um detalhe"))?.text)
        assertEquals("só um detalhe", board.dismiss(problem.id)?.text)
    }

    @Test
    fun theSameProblemIsNotPiledUp() {
        val first = checkNotNull(board.post(Notice("quente", NoticeKind.WARN, sticky = true)))
        repeat(5) { board.post(Notice("quente", NoticeKind.WARN, sticky = true)) }
        assertNull(board.dismiss(first.id))
    }

    @Test
    fun whatIsAboutTheRecordingLeavesWithIt() {
        board.post(Notice("a câmera reduziu", NoticeKind.WARN, sticky = true, recordingOnly = true))
        board.post(Notice("o cartão encheu", NoticeKind.WARN, sticky = true))
        assertEquals("o cartão encheu", board.recordingEnded()?.text)
    }

    @Test
    fun aReadProblemDoesNotFollowThePersonAround() {
        val problem = checkNotNull(board.post(Notice("quebrou", NoticeKind.WARN, sticky = true)))
        // Trocar de modo antes do tempo de ler não esconde o problema.
        assertEquals("quebrou", board.moveOn()?.text)
        board.markRead(problem.id)
        assertEquals("quebrou", board.current?.text)
        assertNull(board.moveOn())
    }

    @Test
    fun aNoticeCanBeCompletedLater() {
        val first = checkNotNull(board.post(Notice("Vídeo salvo")))
        assertEquals("Vídeo salvo. Imagem conferida.", board.replace("Vídeo salvo", Notice("Vídeo salvo. Imagem conferida."))?.text)
        assertEquals(first.id, board.current?.id)
    }
}
