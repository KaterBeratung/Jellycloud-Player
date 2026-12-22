package dev.jellycloud.player.playback;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** Drehung der Sprungknoepfe (JumpTurn), dieselben Faelle wie das Szenario player-jump unter Windows. */
public class JumpTurnTest {
    @Test
    public void zurueckDrehtGegenDenUhrzeigersinn() {
        assertEquals(-360f, new JumpTurn().next(false), 0f);
    }

    @Test
    public void vorDrehtMitDemUhrzeigersinn() {
        assertEquals(360f, new JumpTurn().next(true), 0f);
    }

    @Test
    public void einZweiterDruckHaengtEineDrehungAn() {
        JumpTurn turn = new JumpTurn();
        turn.next(false);
        assertEquals("das Ziel waechst, die laufende Drehung beginnt nicht von vorn", -720f, turn.next(false), 0f);
        assertEquals(-1080f, turn.next(false), 0f);
    }

    @Test
    public void inRuheStehtDerPfeilImmerAufrecht() {
        JumpTurn turn = new JumpTurn();
        for (int i = 0; i < 500; i++) assertEquals("ganze Drehungen", 0f, turn.next(i % 3 != 0) % 360f, 0f);
    }
}
