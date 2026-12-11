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
  #flow([#emph[Clients] \ #note[Repeat requests]],
        [#emph[JVM adapter] \ #note[Same task]],
        [#emph[Simulated service] \ #note[Delay and slots]])
  #v(15pt)
  #align(center)[#text(size:30pt,fill:accent)[↓]]
  #align(center)[#point[Shared measurements]]
  #v(9pt)
  #align(center)[Throughput and p99 latency \ Active calls and slot wait time]
]

#slide[
  == How each model waits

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
]

#slide[
  == Two tests move the bottleneck

  64 clients, 50 ms per call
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
  #point[Peak calls rose from 4 to 64.]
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
  == Throughput levels off at the first limit

  #import "pools.typ": plots
  #plots
  #note[Java, 64 clients, 50 ms per call. Medians of five runs per point.]
]

#slide[
  == Eight slots limit all five models

  #note[64 clients, fixed pools of 64 where applicable]

  #let data = metric=>series("io-stub-bound",metric)
  #bars(names,data("throughput_rps"),160,data("p99_ms").map(x=>calc.round(x,digits:1)),[p99 (ms)])
  #v(9pt)
  #point[At 8 or 16 workers, Scala p99 reached 692–703 ms.]
]

#slide[
  == Tracing slow Scala requests

  #note[Four workers · median run p99 in ms · six pairs per design]
  #v(10pt)
  #let pair = csv("/output/panel/scala-summary.csv",row-type:dictionary)
  #let med(v,key) = {
    let a = pair.filter(r=>r.variant==v).map(r=>float(r.at(key))).sorted()
    int(calc.round((a.at(2)+a.at(3))/2))
  }
  #grid(columns:(165pt,1fr,65pt,1fr,65pt),align:(left,left,right,left,right),row-gutter:16pt,column-gutter:8pt,
    note[Final callback],note[Fused task],[],note[Original chain],[],
    ..("pool","inline").enumerate().map(((i,v))=>{
      let value = med(v,"p99_ms")
      let chain = med("chain-"+v,"p99_ms")
      let bar(x) = rect(width:100%*x/1800,height:21pt,fill:(accent,teal).at(i))
      ([#(("Pool queue","Inline").at(i))],bar(value),emph(str(value)),bar(chain),emph(str(chain)))
    }).flatten())
  #v(22pt)
  #point[Only the fused task improved consistently.]
  #v(7pt)
  #note[Fused p50 rose from 812 to 859 ms. All four rates stayed near 74 requests/s.]
]

#slide[

  == When does asynchronous waiting help?

  #note[Throughput ratio · 32 clients, 8 pool workers, 20 ms per call]
  #v(12pt)
  #let rows = csv("/output/panel/cases-summary.csv",row-type:dictionary)
  #let rates = (m,k)=>float(rows.find(r=>r.case==k and r.model==m).throughput_rps)
  #let gain = (m,a,b)=>str(calc.round(rates(m,b)/rates(m,a),digits:2))+"×"
  #grid(columns:(175pt,1fr,80pt,104pt),align:(left,left,right,right),row-gutter:12pt,
    note[Async / direct],note[64 slots],[],note[4 slots],
    ..models.enumerate().map(((i,m))=>{
      let value = rates(m,"async")/rates(m,"base")
      (text(size:19pt,names.at(i)),rect(width:100%*value/4.2,height:17pt,fill:if i < 2 {accent} else {teal}),emph(gain(m,"base","async")),gain(m,"cap","cap_async"))
    }).flatten())
  #v(11pt)
  #point[At four slots, throughput barely changed.]
]

#slide[

  == When do timed-out calls release slots?

  Expected duration without cancellation
  #v(22pt)
  #align(center)[#block(width:520pt,height:105pt)[
    #place(top+left,dx:-16pt)[#note[0 ms]]
    #place(top+left,dx:68pt)[#text(size:17pt,fill:orange,weight:"bold")[15 ms parent deadline]]
    #place(top+right,dx:15pt)[#note[50 ms nominal delay]]
    #for i in range(4) {
      place(top+left,dy:33pt+16pt*i,line(length:520pt,stroke:(paint:accent,thickness:3pt,dash:"dashed")))
    }
    #place(top+left,dx:156pt,dy:23pt,line(angle:90deg,length:71pt,stroke:2pt+orange))
  ]]
  #align(center)[#point[All 25 original runs showed a cancellation attempt.] \
  #note[Release times remain unknown.] ]
  #v(10pt)
  #align(center)[#note[Separate test · 20 ms calls, 23 ms budget · median timely share below 10%]]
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
  #align(center)[#emph[Check resource release after timeouts.]]
]
