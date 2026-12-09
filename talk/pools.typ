// The two plots use the same linear worker axis. Compile standalone for LaTeX.
#set page(width:720pt,height:260pt,margin:0pt)
#set text(font:"Helvetica Neue",size:16pt,fill:rgb("#19334b"))
#let rows = csv("/output/panel/sensitivity/runs.csv",row-type:dictionary)
#let pools = (4,8,16,32,64,96)
#let colors = (rgb("#00756b"),rgb("#b54715"))
#let chart(metric,title,step) = block(width:350pt,height:216pt)[
  #place(top+center,text(size:18pt,weight:"bold",title))
  #let x(p) = 47pt + p*3pt
  #let y(v) = 177pt - (v / step)*34pt
  #for i in range(5) {
    place(top+left,dx:0pt,dy:y(i*step)-6pt,box(width:41pt,align(right,text(size:14pt,str(i*step)))))
    place(top+left,dx:x(0),dy:y(i*step),line(length:288pt,stroke:0.65pt+rgb("#b9c9d6")))
  }
  #for p in pools {
    place(top+left,dx:x(p)-13pt,dy:185pt,box(width:26pt,align(center,text(size:14pt,str(p)))))
  }
  #for (j,n) in (128,8).enumerate() {
    let v = pools.map(p=>rows.filter(r=>int(r.pool_size)==p and int(r.external_limit)==n).map(r=>float(r.at(metric))).sorted().at(2))
    for i in range(5) {
      place(top+left,line(start:(x(pools.at(i)),y(v.at(i))),end:(x(pools.at(i+1)),y(v.at(i+1))),stroke:2.6pt+colors.at(j)))
    }
    for (p,a) in pools.zip(v) {
      let rad = if j==0 {4.7pt} else {3.3pt}
      place(top+left,dx:x(p)-rad,dy:y(a)-rad,circle(radius:rad,fill:colors.at(j),stroke:0.6pt+white))
    }
  }
]
#let plots = block(width:720pt,height:260pt)[
  #set text(size:16pt)
  #align(center)[#text(fill:colors.at(0),weight:"bold")[128 slots] #h(35pt) #text(fill:colors.at(1),weight:"bold")[8 slots]]
  #place(top+left,dy:32pt,chart("throughput_rps","Requests per second",300))
  #place(top+left,dx:361pt,dy:32pt,chart("avg_external_wait_ms","Mean slot wait (ms)",100))
  #place(top+center,dy:239pt,[Platform workers per pool])
]
#plots
