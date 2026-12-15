// Thesis defense
// Build: typst compile --root . talk/slides.typ talk/build/slides.pdf

#import "@preview/polylux:0.4.0": *

#set page(
  paper: "presentation-16-9",
  footer: context {
    let n = counter(page).get().first()
    if n > 1 {
      align(right)[#text(size: 13pt, fill: rgb("#6b6b6b"))[#n]]
    }
  },
)
#set text(size: 21pt, font: "Helvetica Neue")
#set par(justify: false, leading: 0.65em)
#let accent = rgb("#1f4e79")
#let muted = rgb("#6b6b6b")
#let soft = rgb("#eef3f8")

#show heading.where(level: 2): it => block(
  below: 0.7em,
  text(size: 31pt, weight: "semibold", fill: accent, it.body),
)

#let small(body) = text(size: 16pt, fill: muted, body)
#slide[
  #set align(horizon)
  #text(size: 31pt, weight: "bold")[
    Comparative Analysis of Concurrency Models for JVM-based Backend Services
  ]
  #v(1em)
  Dmitrii Prosvirkin, Innopolis University \
  #small[Supervisor: Eugene Zouev]
  #v(0.6em)
  #small[Bachelor’s thesis, December 2026]
]

#let teal = rgb("#00756b")
#let orange = rgb("#b54715")
#let ink = rgb("#19334b")
#let faint = rgb("#c5d4df")
#set text(fill: ink)
#set par(leading: 0.48em)
#let emph(body) = text(weight: "bold", fill: accent, body)
#let note(body) = text(size: 17pt, fill: muted, body)
#let point(body) = text(size: 24pt, weight: "semibold", fill: teal, body)
#let arrow = text(size: 33pt, fill: accent)[→]
#let flow(a,b,c) = grid(columns:(1fr,auto,1fr,auto,1fr),align:center+horizon,
  a,arrow,b,arrow,c)
#let dots(n, active, color:teal) = {
  for i in range(n) {
    if i > 0 {h(5pt)}
    box(circle(radius:8pt, fill:if i < active {color} else {white},stroke:1.6pt+color))
  }
}

#slide[
  == Why does an order page load slowly?

  #v(64pt)
  #flow(
    [#emph[Customer] \ #note[Opens an order]],
    [#emph[Application] \ #note[Requests delivery date]],
    [#emph[Database] \ #note[Looks up the order]],
  )
  #v(48pt)
  #align(center)[#point[Would more workers help?]]
]

#slide[
  == Where does the request wait?

  #v(12pt)
  #grid(columns:(1fr,1fr),gutter:36pt, align:center,
    [#emph[Worker queue]], [#emph[Connection queue]],
    ..( [#v(20pt) #dots(4,4,color:orange) \ #note[4/4 workers busy]],
        [#v(20pt) #dots(12,9) \ #note[9/12 workers busy]],
        [#v(22pt) #dots(8,4) \ #note[4/8 connections busy]],
        [#v(22pt) #dots(8,8,color:orange) \ #note[8/8 connections busy]] ),
  )
  #v(27pt)
  #align(center)[#note[Example with two different bottlenecks]]
]

#slide[
  == When does a different model help?

  #v(28pt)
  #emph[Research hypothesis]
  #v(8pt)
  #grid(columns:(1fr,1fr),gutter:45pt,
    [#point[Worker-limited scenario] #parbreak() Freeing workers increases throughput when the service has spare capacity.],
    [#point[Service-limited scenario] #parbreak() Throughput becomes similar across models when the service is saturated.])
]

#slide[
  == My benchmark for five JVM models

  #v(18pt)
  #text(size:19pt,grid(columns:(1fr,auto,1.2fr,auto,1fr),row-gutter:6pt,
    align:(_,y)=>if y==0 {center+horizon} else {center+top},
    emph[Closed-loop clients],arrow,emph[JVM concurrency model],arrow,emph[Simulated service],
    note[Fixed concurrency],[],note[Same workload],[],note[Configurable delay \ and capacity]))
  #v(15pt)
  #align(center)[#text(size:30pt,fill:accent)[↓]]
  #align(center)[#point[Shared measurements]]
  #v(9pt)
  #align(center)[Throughput and p99 latency \ Active calls and slot wait time]
]

#slide[
  == How the original adapters wait

  #v(10pt)
  #set text(size:19pt)
  #table(columns:(1fr,1fr,1.15fr),inset:10pt, stroke:(bottom:0.6pt+faint),
    fill:(_,y)=>if y==0 {soft},
    [*JVM model*],[*Direct call*],[*Asynchronous call*],
    [Platform threads],[Worker waits],[Worker waits],
    [Virtual threads],[Virtual thread waits],[Virtual thread waits],
    [Scala Future],[Worker waits],[Callback],
    [ZIO fibers],[Worker waits],[Fiber suspends],
    [Kotlin coroutines],[Worker waits],[Coroutine suspends])
  #v(26pt)
  #align(center)[#point[Can the worker process another request while waiting?]]
]

#slide[
  == Two scenarios, two bottlenecks

  64 clients, 50 ms per call, blocking mode
  #v(25pt)
  #let count(n,label,limited:false) = [
    #text(size:38pt,weight:"bold",fill:if limited {orange} else {accent})[#n] \ #note[#label]
  ]
  #flow(emph[Small pool],count(4,[workers],limited:true),count(128,[slots]))
  #v(24pt)
  #flow(emph[Limited service],count(64,[workers]),count(8,[slots],limited:true))
  #v(23pt)
  #note[Virtual threads bypass the pool. Five runs, 1 s warm-up, 2 s for submissions.]
]

// Keep both the main series and the independent Java control tied to their own CSV.
#let main = csv("/benchmark/results/matrix.summary.csv", row-type:dictionary)
#let control = csv("/output/defense/control/summary.csv", row-type:dictionary)
#let models = ("platform","virtual","scala-future","zio","kotlin")
#let names = ("Platform","Virtual","Scala Future","ZIO","Kotlin")
#let series(scenario,metric) = models.map(m=>float(main.find(r=>r.model==m and r.scenario==scenario).at(metric+"_median")))
#let java(metric) = ("4","64","0").map(n=>float(control.find(r=>r.pool_size==n and r.metric==metric).median))
#let bars(labels,vals,maximum,other,heading,hi:(),digits:1) = {
  let cells = ([],note[Median requests/s],[],note(heading))
  for (i,v) in vals.enumerate() {
    let c = if hi.contains(i) {teal} else {accent}
    let fmt = str(calc.round(v,digits:digits))
    cells.push(text(size:19pt,weight:"medium",labels.at(i)))
    cells.push(rect(width:(100% * v / maximum),height:18pt,fill:c))
    cells.push(text(size:20pt,weight:"bold",fill:c,fmt))
    cells.push(text(size:19pt,str(other.at(i))))
  }
  grid(columns:(183pt,1fr,90pt,133pt),align:(left,left,right,right),row-gutter:if vals.len()==3 {17pt} else {13pt},..cells)
}

#slide[
  == Four workers limit throughput

  #let data = metric=>series("io-pool-bound",metric)
  #bars(names,data("throughput_rps"),1200,data("p99_ms").map(x=>int(calc.round(x))),[p99 (ms)],hi:(1,))
  #v(23pt)
  #point[Only virtual threads bypassed the four-worker pool.]
]

#slide[
  == A larger Java pool closes the gap

  #note[Six blocks with 64 clients and 128 slots]
  #v(5pt)
  #bars(("4 workers","64 workers","Virtual threads"),java("throughput_rps"),1200,java("avg_platform_threads").map(x=>int(x)),[Threads\*],hi:(1,2),digits:0)
  #v(10pt)
  #point[The largest paired gap at 64 calls was 4.5%.]
  #v(2pt)
  #note[\* JVM-wide platform threads. Six longer pairs differed by under 0.6% in the interior window.]
]

#slide[
  == How should each implementation wait?

  #note[32 clients, 20 ms nominal delay, 64 or 4 slots. Five randomized blocks.]
  #v(10pt)
  #set text(size:18pt)
  #table(columns:(1fr,1.42fr,1.42fr),inset:8pt,stroke:(bottom:0.6pt+faint),
    fill:(_,y)=>if y==0 {soft},
    [*Implementation*],[*Blocking client*],[*Async client*],
    [Java platform],[32 workers],[Compose stages],
    [Java virtual],[Thread per request],[Park on completion],
    [Scala Future],[32 dedicated workers],[Bridge to Future],
    [ZIO fibers],[attemptBlocking],[fromCompletionStage],
    [Kotlin coroutines],[Dispatchers.IO],[Suspend with await])
  #v(12pt)
  #note[One timer handles all pending async calls. Two threads publish results.]
]

#let paired = csv("/benchmark/evidence/paired/summary.csv",row-type:dictionary)
#let impl = ("java","virtual","scala","zio","kotlin")
#let value(m,a,n,k) = float(paired.find(r=>r.model==m and r.api==a and r.slots==str(n)).at(k))
#let rounded(x) = str(int(calc.round(x)))
#let pairs = csv("/benchmark/evidence/paired/pairs.csv",row-type:dictionary)
#let tuning(n) = {
  let r = pairs.find(r=>r.denominator=="small" and r.slots==str(n) and r.metric=="rps")
  str(calc.round(float(r.median),digits:2))+"×"
}

#slide[
  == What remains after tuning?

  #note[64 slots, 32 closed-loop clients. Five-run medians within each API. Pool sizes vary.]
  #v(8pt)
  #set text(size:18pt)
  #table(columns:(1.3fr,1fr,1fr,1fr,1fr),align:(left,right,right,right,right),
    inset:7pt,stroke:(bottom:0.6pt+faint),
    fill:(_,y)=>if y==0 {soft},
    [*Client API*],table.cell(colspan:2,align:center)[*Blocking*],table.cell(colspan:2,align:center)[*Asynchronous*],
    [Implementation],[req/s],[p99 (ms)],[req/s],[p99 (ms)],
    ..impl.enumerate().map(((i,m))=>{
      (names.at(i),..("sync","async").map(a=>(
        emph(rounded(value(m,a,64,"rps"))),str(calc.round(value(m,a,64,"p99_ms"),digits:1))
      )).flatten())
    }).flatten())
  #v(9pt)
  #emph[Java throughput with 32 vs. 8 blocking workers]
  #v(3pt)
  #grid(columns:(1fr,1fr),
    point[64 slots: #tuning(64)],point[4 slots: #tuning(4)])
]

#slide[
  == How many platform threads did each use?

  #note[Median JVM-wide peaks with 32 clients and 64 slots]
  #v(12pt)
  #grid(columns:(148pt,1fr,44pt,18pt,1fr,44pt),align:(left,left,right,left,left,right),
    column-gutter:8pt,row-gutter:14pt,
    [],emph[Blocking client],[],[],emph[Async client],[],
    ..impl.enumerate().map(((i,m))=>{
      let bars = ("sync","async").enumerate().map(((j,a))=>{
        let v = value(m,a,64,"peak_threads")
        (rect(width:100%*v/70,height:17pt,fill:(accent,teal).at(j)), emph(rounded(v)))
      }).flatten()
      (names.at(i),bars.at(0),bars.at(1),[],bars.at(2),bars.at(3))
    }).flatten())
  #v(14pt)
  #note[Peak RSS for blocking Java calls rose from 62 MiB (pool) to 77 MiB (virtual).]
]

#slide[
  == Was Kotlin 12% faster than Java?

  #note[Asynchronous client, four slots. Each column pairs two runs in the same block.]
  #v(17pt)
  #let row = pairs.find(r=>r.numerator=="kotlin" and r.api=="async" and r.slots=="4" and r.metric=="rps")
  #let runs = csv("/benchmark/evidence/paired/runs.csv",row-type:dictionary)
  #let hold(m,i) = calc.round(float(runs.find(r=>r.model==m and r.api=="async" and r.slots=="4" and r.block==str(i)).hold_ms),digits:1)
  #let line(label,fn) = (label,..range(1,6).map(i=>text(fill:if i==2 {orange} else {ink},str(fn(i)))))
  #set text(size:19pt)
  #grid(columns:(220pt,1fr,1fr,1fr,1fr,1fr),align:(left,right,right,right,right,right),row-gutter:14pt,
    ..line(emph[Block],i=>i),
    ..line([Java slot time (ms)],i=>hold("java",i)),
    ..line([Kotlin slot time (ms)],i=>hold("kotlin",i)),
    ..line(emph[Kotlin / Java rate],i=>calc.round(float(row.at("b"+str(i))),digits:3)))
  #v(25pt)
  #point[The median paired rate ratio was #calc.round(float(row.median),digits:3).]
  #v(7pt)
  #note[Separate medians were 168.5 and 150.7 requests/s. Only block 2 showed a large gap.]
]

#slide[
  == Did successful requests meet the deadline?

  #note[20 ms calls, 23 ms budget. Median share of all requests in five runs.]
  #v(20pt)
  #let audits = csv("/output/panel/deadline-summary.csv",row-type:dictionary)
  #let share(m,k) = {
    let v = audits.filter(r=>r.model==m).map(r=>float(r.at(k))).sorted().at(2)
    str(calc.round(v,digits:2))+"%"
  }
  #grid(columns:(1fr,1fr,1fr),align:(left,right,right),row-gutter:18pt,
    [],emph[Reported success],emph[On time],
    ..(2,4).map(i=>(
      names.at(i),point(share(models.at(i),"success_pct")),
      text(size:24pt,weight:"bold",fill:orange,share(models.at(i),"timely_pct"))
    )).flatten())
  #v(32pt)
  #note[In a separate 15 ms test, all 25 runs recorded a cancellation attempt. We did not measure when the child calls released their slots.]
]

#slide[
  == Where should we limit concurrency?

  #align(center)[#emph[Which resource fills first?]]
  #align(center)[#block(width:360pt,height:42pt)[
    #place(top+center,line(length:18pt,angle:90deg,stroke:2pt+accent))
    #place(top+left,dy:18pt,line(length:360pt,stroke:2pt+accent))
    #for x in (0pt,360pt) { place(top+left,dx:x,dy:18pt,line(length:24pt,angle:90deg,stroke:2pt+accent)) }
  ]]
  #grid(columns:(1fr,1fr),gutter:32pt,align:center,
    [#point[Worker pool] #parbreak() Test a larger pool or a different waiting strategy.],
    [#point[Database connections] #parbreak() Limit calls and measure waiting time.])
  #v(24pt)
  #align(center)[#emph[Measure queue time before the call and after it returns.]]
]
