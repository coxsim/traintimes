val demoStations=listOf(did,pad,rdg,Station("OXF","Oxford"),Station("SWI","Swindon"),
    Station("BRI","Bristol Temple Meads"),Station("BTH","Bath Spa"),Station("MAI","Maidenhead"),
    Station("SLO","Slough"),Station("TWY","Twyford"),Station("NBY","Newbury"),Station("CDF","Cardiff Central"))

fun demoLegs(from:String,to:String?,start:Long,stamp:Stamp):List<Leg> {
    val a=demoStations.first { it.code==from }
    val b=demoStations.first { it.code==(to ?: if(from=="PAD") "DID" else "PAD") }
    val short="RDG" in listOf(from,to)
    val legs=(0..19).map { i ->
        val dep=(start/(15*MIN)*15+5+i*15)*MIN
        val n=((dep/MIN/15)%8).toInt()
        val delay=when(n){ 1->6; 5->4; else->0 }
        val arr=dep+(if(short) (if("DID" in listOf(from,to)) 14 else 24) else listOf(39,42,38,47)[n%4])*MIN
        val plat=(if(from=="PAD") listOf(8,4,3,10) else listOf(2,2,3,2))[n%4].toString()
        val calls=buildList {
            add(Call(a,departure=dep,etd=dep+delay*MIN,platform=plat.takeIf{n%3!=2},planned=plat,cancelled=n==7))
            if(!short) add(Call(rdg,dep+16*MIN,dep+18*MIN,platform="10"))
            add(Call(b,arr,eta=arr+delay*MIN,platform=if(to=="RDG") "11" else "4"))
        }
        Leg("$from-${b.code}-$dep","Great Western Railway",calls,stamp,
            when(n){7->"Cancelled due to a train fault";1,5->"Delayed by an earlier signalling fault";else->""})
    }
    return legs
}
