package com.lotosi.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LotteryMathematicalModelsTest {
    @Test fun lotto535ProbabilitySpaceSumsToOne() {
        assertEquals(324_632L,Lotto535MathematicalEngine.mainCombinations)
        assertEquals(3_895_584L,Lotto535MathematicalEngine.totalCombinations)
        val sum=(0..5).sumOf { Lotto535MathematicalEngine.probability(it,true)+Lotto535MathematicalEngine.probability(it,false) }
        assertEquals(1.0,sum,1e-12)
    }
    @Test fun lotto535ScoringAndValidation() {
        assertEquals(90.0,Lotto535MathematicalEngine.expectedSum,0.0)
        assertEquals(0.0,Lotto535MathematicalEngine.scoreCombination(listOf(4,11,18,25,32)),0.0)
        assertThrowsIllegalArgument { Lotto535MathematicalEngine.scoreCombination(listOf(1,1,2,3,4)) }
    }
    @Test fun lotto535WheelHasConditionalFullCoverage() {
        val w=Lotto535MathematicalEngine.buildWheel(listOf(3,7,12,16,20,24,28,31,35),3)
        assertTrue(w.fullCoverage)
        assertEquals(84,w.totalRequiredSubsets)
        assertEquals(w.totalRequiredSubsets,w.coveredRequiredSubsets)
        assertTrue(w.tickets.size<126)
    }
    @Test fun mega645ProbabilitiesAndBreakEven() {
        assertEquals(8_145_060L,Mega645MathematicalEngine.totalCombinations)
        assertEquals(138.0,Mega645MathematicalEngine.expectedSum,0.0)
        assertEquals(1.0,(0..6).sumOf { Mega645MathematicalEngine.probability(it) },1e-12)
        assertTrue(Mega645MathematicalEngine.breakevenJackpot(mapOf(5 to 10_000_000.0,4 to 300_000.0,3 to 30_000.0))>0.0)
    }
    @Test fun mega645ScoringAndWheel() {
        assertEquals(-0.96,Mega645MathematicalEngine.scoreCombination(listOf(5,14,21,28,36,42)),1e-12)
        val w=Mega645MathematicalEngine.buildWheel(listOf(2,8,13,17,22,26,31,35,40,44),3)
        assertTrue(w.fullCoverage)
        assertEquals(120,w.totalRequiredSubsets)
    }
    @Test fun power655SpecialProbabilityAndNormalization() {
        assertEquals(28_989_675L,Power655MathematicalEngine.totalCombinations)
        assertEquals(168.0,Power655MathematicalEngine.expectedSum,0.0)
        assertEquals(6.0/28_989_675.0,Power655MathematicalEngine.probability(5,true),1e-15)
        assertEquals(288.0/28_989_675.0,Power655MathematicalEngine.probability(5,false),1e-15)
        val sum=(0..6).sumOf { k->if(k==5) Power655MathematicalEngine.probability(k,true)+Power655MathematicalEngine.probability(k,false) else Power655MathematicalEngine.probability(k) }
        assertEquals(1.0,sum,1e-12)
        assertEquals(0.0,Power655MathematicalEngine.probability(4,true),0.0)
    }
    @Test fun power655EvUsesSuppliedJackpots() {
        val ev=Power655MathematicalEngine.expectedValue(35_000_000_000.0,5_000_000_000.0)
        assertTrue(ev.grossEv>0.0)
        assertEquals(ev.grossEv-10_000.0,ev.netEv,1e-8)
        assertTrue(Power655MathematicalEngine.breakevenJackpot1(5_000_000_000.0)>0.0)
    }
    @Test fun max3dDigitAndProbabilityEquations() {
        assertEquals(13,Max3DMathematicalEngine.digitSum("049"))
        assertEquals(0.02,Max3DMathematicalEngine.probabilitySingleDraw(20),0.0)
        assertTrue(Max3DMathematicalEngine.probabilityAtLeastOneMatch(20)<Max3DMathematicalEngine.expectedMatchCount(20))
        assertThrowsIllegalArgument { Max3DMathematicalEngine.scoreNumber("1A2") }
    }
    @Test fun max3dBoxWheelPermutationsKeepLeadingZero() {
        assertEquals(24,Max3DMathematicalEngine.buildBoxWheel(listOf(1,4,7,9)).size)
        val w=Max3DMathematicalEngine.buildBoxWheel(listOf(0,2,5))
        assertEquals(6,w.size)
        assertTrue(w.contains("025"))
    }
    @Test fun max3dTopFilterUsesFrequencyAndGap() {
        val top=Max3DMathematicalEngine.filterTopNumbers(listOf("49","535","184","777","265"),3,mapOf("049" to 3.0),mapOf("049" to 2.0))
        assertEquals(3,top.size)
        assertEquals("049",top.first().first)
    }
    @Test fun max3dProPairProbabilityAndEv() {
        assertEquals(0.002,Max3DProMathematicalEngine.probabilityExactPair(2),0.0)
        assertEquals(8.0/1_000_000.0,Max3DProMathematicalEngine.probabilityBothGroups(2,4),0.0)
        assertEquals(4.0/1_000_000.0,Max3DProMathematicalEngine.probabilityBothGroups(2,2,false),0.0)
        assertThrowsIllegalArgument { Max3DProMathematicalEngine.probabilityBothGroups(2,4,false) }
        val ev=Max3DProMathematicalEngine.expectedValue(mapOf("example" to (0.001 to 100_000.0)))
        assertEquals(100.0,ev.grossEv,1e-9)
    }
    @Test fun max3dProPairWheelDistinguishesFullAndPartial() {
        val pool=listOf("128","347","519","682","794","905")
        val full=Max3DProMathematicalEngine.buildPairWheel(pool,30)
        assertEquals(30,full.totalOrderedPairs)
        assertTrue(full.fullCoverage)
        val capped=Max3DProMathematicalEngine.buildPairWheel(pool,15)
        assertEquals(15,capped.coveredOrderedPairs)
        assertFalse(capped.fullCoverage)
    }
    @Test fun max3dAndMax3dProScoringApisAreConsistent() {
        assertEquals(21,Max3DProMathematicalEngine.digitSum("777"))
        assertEquals(Max3DMathematicalEngine.scoreNumber("777"),Max3DProMathematicalEngine.scoreNumber("777"),0.0)
    }
    @Test fun wheelsRejectInvalidOrOversizedInput() {
        assertThrowsIllegalArgument { Lotto535MathematicalEngine.buildWheel(listOf(1,2,3,4),3) }
        assertThrowsIllegalArgument { Mega645MathematicalEngine.buildWheel((1..25).toList(),3) }
        assertThrowsIllegalArgument { Power655MathematicalEngine.buildWheel(listOf(0,1,2,3,4,5),3) }
    }
    private fun assertThrowsIllegalArgument(block:()->Unit) {
        try { block(); fail("Expected IllegalArgumentException.") }
        catch (_:IllegalArgumentException) { }
    }
}
