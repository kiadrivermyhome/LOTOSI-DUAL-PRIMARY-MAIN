package com.lotosi.app.domain

import java.util.BitSet
import kotlin.math.abs
import kotlin.math.round

data class LotteryEvTier(val tier:String,val probability:Double,val prizeAmount:Double) {
    init {
        require(tier.isNotBlank() && probability.isFinite() && probability>=0.0)
        require(prizeAmount.isFinite() && prizeAmount>=0.0)
    }
}
data class LotteryEvContribution(val tier:String,val probability:Double,val odds:Double,val prizeAmount:Double,val contribution:Double)
data class LotteryExpectedValueReport(val grossEv:Double,val netEv:Double,val roiPercent:Double,val ticketPrice:Double,val breakdown:List<LotteryEvContribution>)
data class LotteryScoringWeights(val frequency:Double,val gap:Double,val sumDeviation:Double,val penalty:Double) {
    init { require(listOf(frequency,gap,sumDeviation,penalty).all { it.isFinite() }) }
}
data class LotteryWheelCoverage(
    val tickets:List<List<Int>>,val requiredSubsetSize:Int,val totalRequiredSubsets:Int,
    val coveredRequiredSubsets:Int,val fullCoverage:Boolean,val conditionalGuarantee:String
)
data class Max3DPairWheel(val pairs:List<Pair<String,String>>,val totalOrderedPairs:Int,val coveredOrderedPairs:Int,val fullCoverage:Boolean)

private object LotteryMath {
    fun choose(n:Int,k:Int):Long {
        if(n<0 || k<0 || k>n) return 0L
        val r=minOf(k,n-k)
        var value=1L
        for(i in 1..r) value=value*(n-r+i)/i
        return value
    }
    fun ev(tiers:List<LotteryEvTier>,price:Double):LotteryExpectedValueReport {
        require(price.isFinite() && price>0.0)
        val lines=tiers.map { LotteryEvContribution(it.tier,it.probability,
            if(it.probability>0.0) 1.0/it.probability else Double.POSITIVE_INFINITY,
            it.prizeAmount,it.probability*it.prizeAmount) }
        val gross=lines.sumOf { it.contribution }
        val net=gross-price
        return LotteryExpectedValueReport(gross,net,net/price*100.0,price,lines)
    }
    fun round4(x:Double)=round(x*10_000.0)/10_000.0
    fun score(
        xs:List<Int>,max:Int,k:Int,low:Int,expected:Double,freq:Map<Int,Double>,gap:Map<Int,Double>,
        w:LotteryScoringWeights,parityExtreme:Double,parityNear:Double,
        lowExtreme:Double,lowNear:Double,penalizeLowNear:Boolean
    ):Double {
        require(xs.size==k && xs.all { it in 1..max } && xs.distinct().size==k)
        require(freq.values.all { it.isFinite() } && gap.values.all { it.isFinite() })
        val f=xs.sumOf { freq[it]?:0.0 }
        val g=xs.sumOf { gap[it]?:0.0 }
        val dev=abs(xs.sum().toDouble()-expected)
        val e=xs.count { it%2==0 }
        val l=xs.count { it<=low }
        var p=0.0
        if(e==0 || e==k) p+=parityExtreme else if(e==1 || e==k-1) p+=parityNear
        if(l==0 || l==k) p+=lowExtreme else if(penalizeLowNear && (l==1 || l==k-1)) p+=lowNear
        return round4(w.frequency*f+w.gap*g-w.sumDeviation*dev-w.penalty*p)
    }
    fun combos(values:List<Int>,r:Int):List<List<Int>> {
        val out=mutableListOf<List<Int>>()
        val current=mutableListOf<Int>()
        fun visit(start:Int) {
            if(current.size==r) { out+=current.toList(); return }
            val needed=r-current.size
            for(i in start..(values.size-needed)) {
                current+=values[i]; visit(i+1); current.removeAt(current.lastIndex)
            }
        }
        visit(0)
        return out
    }
}

/** Wheel guarantee is conditional on all winning k numbers being inside the user-selected pool. */
private object LotteryWheelBuilder {
    private const val MAX_CANDIDATES=20_000L
    private const val MAX_TARGETS=10_000L
    fun build(raw:List<Int>,domainMax:Int,k:Int,t:Int,minT:Int,label:String):LotteryWheelCoverage {
        require(raw.all { it in 1..domainMax }) { "Pool values must be within 1..$domainMax." }
        val pool=raw.distinct().sorted()
        require(t in minT..k && k<=pool.size) { "Require $minT <= t <= $k <= pool size." }
        val nCandidates=LotteryMath.choose(pool.size,k)
        val nTargets=LotteryMath.choose(pool.size,t)
        require(nCandidates<=MAX_CANDIDATES) { "Wheel candidate space $nCandidates exceeds safe limit $MAX_CANDIDATES." }
        require(nTargets<=MAX_TARGETS) { "Wheel target space $nTargets exceeds safe limit $MAX_TARGETS." }
        val candidates=LotteryMath.combos(pool,k)
        val targets=LotteryMath.combos(pool,t)
        val index=targets.withIndex().associate { it.value to it.index }
        val coverage=candidates.map { c -> BitSet(targets.size).also { bits ->
            LotteryMath.combos(c,t).forEach { bits.set(index.getValue(it)) }
        } }
        val uncovered=BitSet(targets.size).apply { set(0,targets.size) }
        val selected=mutableListOf<Int>()
        while(uncovered.cardinality()>0) {
            var best=-1
            var bestGain=0
            for(i in coverage.indices) {
                val overlap=coverage[i].clone() as BitSet
                overlap.and(uncovered)
                val gain=overlap.cardinality()
                if(gain>bestGain) { bestGain=gain; best=i }
            }
            if(best<0) break
            selected+=best
            uncovered.andNot(coverage[best])
        }
        val retained=selected.toMutableList()
        selected.asReversed().forEach { idx ->
            val union=BitSet(targets.size)
            retained.filter { it!=idx }.forEach { union.or(coverage[it]) }
            if(union.cardinality()==targets.size) retained.remove(idx)
        }
        val finalCoverage=BitSet(targets.size)
        retained.forEach { finalCoverage.or(coverage[it]) }
        val count=finalCoverage.cardinality()
        val message=if(count==targets.size) {
            "If all winning $k numbers are inside the selected pool, at least one $label ticket shares at least $t numbers."
        } else {
            "No full-coverage guarantee: "+count+" of "+targets.size+" required subsets are covered."
        }
        return LotteryWheelCoverage(retained.map { candidates[it] },t,targets.size,count,count==targets.size,message)
    }
}

/** Lotto 5/35: five MAIN from 1..35 and one independent SPECIAL from 1..12. */
object Lotto535MathematicalEngine {
    const val MAIN_POOL_SIZE=35
    const val PICK_COUNT=5
    const val SPECIAL_POOL_SIZE=12
    const val DEFAULT_TICKET_PRICE=10_000.0
    val mainCombinations=LotteryMath.choose(35,5)
    val totalCombinations=mainCombinations*12
    val expectedSum=5*(35+1)/2.0
    fun probability(mainMatches:Int,specialMatches:Boolean):Double {
        if(mainMatches !in 0..5) return 0.0
        val pm=LotteryMath.choose(5,mainMatches).toDouble()*
            LotteryMath.choose(30,5-mainMatches).toDouble()/mainCombinations
        val ps=if(specialMatches) 1.0/12.0 else 11.0/12.0
        return pm*ps
    }
    fun expectedValue(prizes:Map<Pair<Int,Boolean>,Double>,price:Double=DEFAULT_TICKET_PRICE)=
        LotteryMath.ev(prizes.map { (tier,p)->LotteryEvTier(
            tier.first.toString()+" MAIN + "+(if(tier.second) "SPECIAL" else "NO SPECIAL"),
            probability(tier.first,tier.second),p) },price)
    fun scoreCombination(
        xs:List<Int>,freq:Map<Int,Double> = emptyMap(),gap:Map<Int,Double> = emptyMap(),
        weights:LotteryScoringWeights=LotteryScoringWeights(1.0,1.0,0.15,2.0)
    )=LotteryMath.score(xs,35,5,17,expectedSum,freq,gap,weights,2.0,0.5,2.0,0.0,false)
    fun buildWheel(pool:List<Int>,t:Int=3)=LotteryWheelBuilder.build(pool,35,5,t,2,"Lotto 5/35")
}

/** Mega 6/45 hypergeometric model. */
object Mega645MathematicalEngine {
    const val POOL_SIZE=45
    const val PICK_COUNT=6
    const val DEFAULT_TICKET_PRICE=10_000.0
    val totalCombinations=LotteryMath.choose(45,6)
    val expectedSum=6*46/2.0
    fun probability(matches:Int):Double {
        if(matches !in 0..6) return 0.0
        return (LotteryMath.choose(6,matches)*LotteryMath.choose(39,6-matches)).toDouble()/totalCombinations
    }
    fun expectedValue(prizes:Map<Int,Double>,price:Double=DEFAULT_TICKET_PRICE)=
        LotteryMath.ev(prizes.entries.sortedByDescending { it.key }.map { (k,p)->
            LotteryEvTier("$k MAIN matches",probability(k),p) },price)
    fun breakevenJackpot(fixed:Map<Int,Double>,price:Double=DEFAULT_TICKET_PRICE):Double {
        require(price.isFinite() && price>0.0)
        val fixedEv=fixed.filterKeys { it<6 }.entries.sumOf { (k,p)->probability(k)*p }
        return maxOf(0.0,(price-fixedEv)/probability(6))
    }
    fun scoreCombination(
        xs:List<Int>,freq:Map<Int,Double> = emptyMap(),gap:Map<Int,Double> = emptyMap(),
        weights:LotteryScoringWeights=LotteryScoringWeights(1.0,1.0,0.12,2.0)
    )=LotteryMath.score(xs,45,6,22,expectedSum,freq,gap,weights,2.5,0.75,2.5,0.75,true)
    fun buildWheel(pool:List<Int>,t:Int=3)=LotteryWheelBuilder.build(pool,45,6,t,3,"Mega 6/45")
}

/** Power 6/55, with Jackpot 2 separated by the special-number match. */
object Power655MathematicalEngine {
    const val POOL_SIZE=55
    const val PICK_COUNT=6
    const val DEFAULT_TICKET_PRICE=10_000.0
    val totalCombinations=LotteryMath.choose(55,6)
    val expectedSum=6*56/2.0
    fun probability(matches:Int,specialMatch:Boolean=false):Double {
        if(matches !in 0..6) return 0.0
        if(matches==5) {
            val ways=LotteryMath.choose(6,5)*(if(specialMatch) 1L else 48L)
            return ways.toDouble()/totalCombinations
        }
        if(specialMatch) return 0.0
        return (LotteryMath.choose(6,matches)*LotteryMath.choose(49,6-matches)).toDouble()/totalCombinations
    }
    fun expectedValue(
        jp1:Double,jp2:Double,
        fixed:Map<Int,Double> = mapOf(5 to 40_000_000.0,4 to 500_000.0,3 to 50_000.0),
        price:Double=DEFAULT_TICKET_PRICE
    ):LotteryExpectedValueReport {
        require(jp1>=0.0 && jp1.isFinite() && jp2>=0.0 && jp2.isFinite())
        return LotteryMath.ev(listOf(
            LotteryEvTier("Jackpot 1 (6 MAIN)",probability(6),jp1),
            LotteryEvTier("Jackpot 2 (5 MAIN + SPECIAL)",probability(5,true),jp2),
            LotteryEvTier("First prize (5 MAIN)",probability(5),fixed[5]?:0.0),
            LotteryEvTier("Second prize (4 MAIN)",probability(4),fixed[4]?:0.0),
            LotteryEvTier("Third prize (3 MAIN)",probability(3),fixed[3]?:0.0)
        ),price)
    }
    fun breakevenJackpot1(
        jp2:Double,fixed:Map<Int,Double> = mapOf(5 to 40_000_000.0,4 to 500_000.0,3 to 50_000.0),
        price:Double=DEFAULT_TICKET_PRICE
    ):Double {
        val without=expectedValue(0.0,jp2,fixed,price).grossEv
        return maxOf(0.0,(price-without)/probability(6))
    }
    fun scoreCombination(
        xs:List<Int>,freq:Map<Int,Double> = emptyMap(),gap:Map<Int,Double> = emptyMap(),
        weights:LotteryScoringWeights=LotteryScoringWeights(1.0,1.0,0.10,2.0)
    )=LotteryMath.score(xs,55,6,27,expectedSum,freq,gap,weights,2.5,0.75,2.5,0.75,true)
    fun buildWheel(pool:List<Int>,t:Int=3)=LotteryWheelBuilder.build(pool,55,6,t,3,"Power 6/55")
}

/**
 * MAX 3D: n/1000 is retained as expected match-count over n prize positions.
 * The at-least-one probability below explicitly assumes independent draws with replacement.
 */
object Max3DMathematicalEngine {
    const val CODE_SPACE=1000
    const val EXPECTED_DIGIT_SUM=13.5
    fun probabilitySingleDraw(size:Int):Double {
        require(size in 0..CODE_SPACE)
        return size.toDouble()/CODE_SPACE
    }
    fun expectedMatchCount(size:Int)=probabilitySingleDraw(size)
    fun probabilityAtLeastOneMatch(size:Int):Double {
        require(size in 0..CODE_SPACE)
        var noMatch=1.0
        repeat(size) { noMatch*=1.0-1.0/CODE_SPACE }
        return 1.0-noMatch
    }
    fun expectedValue(tiers:Map<String,Pair<Int,Double>>,price:Double=10_000.0)=
        LotteryMath.ev(tiers.map { (n,v)->LotteryEvTier(n,expectedMatchCount(v.first),v.second) },price)
    fun digitSum(code:String)=normalizeCode(code).sumOf { it.digitToInt() }
    fun scoreNumber(
        code:String,freq:Map<String,Double> = emptyMap(),gap:Map<String,Double> = emptyMap(),
        weights:LotteryScoringWeights=LotteryScoringWeights(1.0,1.0,0.4,1.5)
    ):Double {
        val normalized=normalizeCode(code)
        require(freq.values.all { it.isFinite() } && gap.values.all { it.isFinite() })
        val digits=normalized.map { it.digitToInt() }
        val dev=abs(digitSum(normalized)-EXPECTED_DIGIT_SUM)
        var penalty=0.0
        if(digits.distinct().size==1) penalty+=2.0
        val evens=digits.count { it%2==0 }
        if(evens==0 || evens==3) penalty+=1.0
        return LotteryMath.round4(weights.frequency*(freq[normalized]?:0.0)+
            weights.gap*(gap[normalized]?:0.0)-weights.sumDeviation*dev-weights.penalty*penalty)
    }
    fun buildBoxWheel(pool:List<Int>):List<String> {
        require(pool.all { it in 0..9 })
        val digits=pool.distinct().sorted()
        require(digits.size>=3)
        val out=sortedSetOf<String>()
        fun permute(prefix:String,remaining:List<Int>) {
            if(prefix.length==3) { out+=prefix; return }
            remaining.forEachIndexed { i,d->permute(prefix+d,remaining.filterIndexed { j,_->j!=i }) }
        }
        permute("",digits)
        return out.toList()
    }
    fun filterTopNumbers(
        candidates:List<String>,topN:Int=10,freq:Map<String,Double> = emptyMap(),gap:Map<String,Double> = emptyMap()
    ):List<Pair<String,Double>> {
        require(topN>=0)
        return candidates.distinct().map { raw->
            val code=normalizeCode(raw)
            code to scoreNumber(code,freq,gap)
        }.sortedWith(compareByDescending<Pair<String,Double>> { it.second }.thenBy { it.first }).take(topN)
    }
    internal fun normalizeCode(raw:String):String {
        require(raw.isNotEmpty() && raw.length<=3 && raw.all { it in '0'..'9' })
        return raw.padStart(3,'0')
    }
}

/** MAX 3D Pro: two ordered three-digit groups on one basic ticket. */
object Max3DProMathematicalEngine {
    const val CODE_SPACE=1000
    const val PAIR_SPACE=1_000_000
    const val EXPECTED_DIGIT_SUM=13.5
    fun probabilityExactPair(size:Int):Double {
        require(size in 0..CODE_SPACE)
        return size.toDouble()/CODE_SPACE
    }
    fun probabilityBothGroups(size1:Int,size2:Int,ordered:Boolean=true):Double {
        require(size1 in 0..CODE_SPACE && size2 in 0..CODE_SPACE)
        return if(ordered) size1.toDouble()*size2.toDouble()/PAIR_SPACE else {
            require(size1==size2) { "Unordered same-tier pair requires equal group sizes." }
            val p=size1.toDouble()/CODE_SPACE
            p*p
        }
    }
    fun expectedValue(tiers:Map<String,Pair<Double,Double>>,price:Double=10_000.0)=
        LotteryMath.ev(tiers.map { (n,v)->LotteryEvTier(n,v.first,v.second) },price)
    fun digitSum(code:String)=Max3DMathematicalEngine.digitSum(code)
    fun scoreNumber(
        code:String,freq:Map<String,Double> = emptyMap(),gap:Map<String,Double> = emptyMap(),
        weights:LotteryScoringWeights=LotteryScoringWeights(1.0,1.0,0.4,1.5)
    )=Max3DMathematicalEngine.scoreNumber(code,freq,gap,weights)
    fun buildPairWheel(pool3d:List<String>,maxPairs:Int=30):Max3DPairWheel {
        require(maxPairs>=0)
        val pool=pool3d.map { Max3DMathematicalEngine.normalizeCode(it) }.distinct()
        require(pool.size>=2)
        val all=pool.flatMap { a->pool.filter { it!=a }.map { b->a to b } }
        if(all.size<=maxPairs) return Max3DPairWheel(all,all.size,all.size,true)
        val usage=pool.associateWith { 0 }.toMutableMap()
        val remaining=all.toMutableList()
        val selected=mutableListOf<Pair<String,String>>()
        while(remaining.isNotEmpty() && selected.size<maxPairs) {
            var best=0
            var minUsage=Int.MAX_VALUE
            remaining.forEachIndexed { i,p->
                val n=usage.getValue(p.first)+usage.getValue(p.second)
                if(n<minUsage) { minUsage=n; best=i }
            }
            val p=remaining.removeAt(best)
            selected+=p
            usage[p.first]=usage.getValue(p.first)+1
            usage[p.second]=usage.getValue(p.second)+1
        }
        return Max3DPairWheel(selected,all.size,selected.size,selected.size==all.size)
    }
}
