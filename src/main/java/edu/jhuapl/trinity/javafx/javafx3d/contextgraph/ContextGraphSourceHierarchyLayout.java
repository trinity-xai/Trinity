package edu.jhuapl.trinity.javafx.javafx3d.contextgraph;

import edu.jhuapl.trinity.data.graph.GraphDirectedCollection;
import edu.jhuapl.trinity.data.graph.GraphEdge;
import java.util.*;
import java.util.function.BooleanSupplier;
import static edu.jhuapl.trinity.javafx.javafx3d.contextgraph.ContextGraphSourceHierarchyCatalog.checkCancelled;

/** Distributed local hierarchies in a contextual Poincare embedding. No graph mutation. */
public final class ContextGraphSourceHierarchyLayout {
    private static final double CAP=0.985, UNIT=0.115;
    private ContextGraphSourceHierarchyLayout() { }

    public record Basis(boolean explicit, String target, int targetCount, int round) { }
    public record Result(ContextGraphHyperbolicLayout.LayoutResult layout,
            ContextGraphSourceHierarchyScaffold scaffold, Map<String,Basis> contextualBasis,
            int explicitContextCount, int affinityContextCount, int hierarchyClamps,
            int contextClamps, int coincidentEntities, double localVolumeUnit) {
        public Result { contextualBasis=Map.copyOf(contextualBasis); }
        public String coverage() {
            var d=scaffold.diagnostics();
            int h=layout.positions().size()-contextualBasis.size();
            return String.format(Locale.ROOT,"Source hierarchy: %d/%d hierarchy entities, %d depth levels, %d multi-parent; context: %d; unresolved: %d (Search or Classic to inspect)",
                h,d.hierarchyEntities(),d.maxDepth()+1,d.multiParentEntities(),contextualBasis.size(),d.totalEntities()-layout.positions().size());
        }
        public String summary() {
            return coverage()+String.format(Locale.ROOT,"%nDistributed local hierarchy; scope: %s; roots=%d; cycles=%d; selected assertions=%d; explicit context=%d; affinity context=%d; local volume unit=%.3f; hierarchy clamps=%d; context clamps=%d; coincident occupants=%d",
                scaffold.scope(),scaffold.diagnostics().roots(),scaffold.diagnostics().cyclicGroups(),scaffold.assertions().size(),explicitContextCount,affinityContextCount,localVolumeUnit,hierarchyClamps,contextClamps,coincidentEntities);
        }
    }
    private record Link(int a,int b,double weight,double length) { }
    private record Edge(int a,int b,int index,boolean hierarchy) { }
    private record Assignment(int node,int branch,int target,int count,boolean explicit) { }
    private record Pair(int a,int b) implements Comparable<Pair> {
        static Pair of(int a,int b) { return a<=b?new Pair(a,b):new Pair(b,a); }
        public int compareTo(Pair p) { int c=Integer.compare(a,p.a); return c==0?Integer.compare(b,p.b):c; }
    }
    private record Item(int node,boolean own,int mass,double[] reference) { }
    private record Box(List<Item> items,double[] lo,double[] hi) { }
    private record Coordinate(long x,long y,long z) { }

    static Result compute(GraphDirectedCollection graph,ContextGraphSourceHierarchyScaffold source,
            ContextGraphClassicScaffold classic,ContextGraphAffinityModel affinity,
            ContextGraphHyperbolicPackingParams params,BooleanSupplier cancelled) {
        checkCancelled(cancelled);
        if(source.diagnostics().hierarchyEntities()==0) throw new IllegalArgumentException("No eligible source hierarchy; select Classic or Context-Aware");
        List<String> ids=classic.entityIds(); int n=ids.size();
        if(!ids.equals(affinity.entityIds())) throw new IllegalArgumentException("Mismatched source graph snapshots");
        Map<String,Integer> index=new HashMap<>(); for(int i=0;i<n;i++) index.put(ids.get(i),i);
        var reference=ContextGraphContextualPlacement.compute(classic,affinity,ContextGraphHyperbolicPackingParams.defaults(),cancelled).layout().positions();
        double[][] ref=new double[n][]; double[] mean=new double[3]; int refCount=0;
        for(int i=0;i<n;i++) { checkCancelled(cancelled); double[] p=reference.get(ids.get(i)); if(p!=null) { ref[i]=log(p); add(mean,ref[i],1); refCount++; } }
        if(refCount>0) for(int k=0;k<3;k++)mean[k]/=refCount;
        for(double[] p:ref) if(p!=null)add(p,mean,-1);
        var groups=source.groups(); int[] representative=new int[groups.size()];
        for(var g:groups) representative[g.id()]=index.get(g.anchorAssertion()==null?g.members().getFirst():g.anchorAssertion().link().childId());
        List<Integer> roots=source.roots().stream().map(g->representative[g]).sorted().toList(); int m=roots.size();
        Map<Integer,Integer> rootIndex=new HashMap<>(); for(int o=0;o<m;o++) rootIndex.put(roots.get(o),o);
        int[] parent=new int[n], depth=new int[n], owner=new int[n]; Arrays.fill(parent,-2); Arrays.fill(depth,-1); Arrays.fill(owner,-1);
        List<Integer> order=new ArrayList<>(n);
        // Expand SCCs as a local packing unit. The representative-to-member links below are
        // computational only; they never become graph edges or additional semantic depth.
        for(int group:source.topologicalOrder()) {
            checkCancelled(cancelled); var g=groups.get(group); int r=representative[group];
            parent[r]=g.anchorParent()<0?-1:index.get(g.anchorAssertion().link().parentId());
            owner[r]=parent[r]<0?rootIndex.get(r):owner[parent[r]]; depth[r]=g.depth(); order.add(r);
            for(String id:g.members()) { int i=index.get(id); if(i!=r) { parent[i]=r; owner[i]=owner[r]; depth[i]=g.depth(); order.add(i); } }
        }
        List<List<Integer>> explicit=new ArrayList<>(n), reverseExplicit=new ArrayList<>(n), reverseAffinity=new ArrayList<>(n);
        List<SortedMap<Integer,Double>> inferred=new ArrayList<>(n);
        for(int i=0;i<n;i++) { explicit.add(new ArrayList<>()); reverseExplicit.add(new ArrayList<>()); reverseAffinity.add(new ArrayList<>()); inferred.add(new TreeMap<>()); }
        for(int i=0;i<n;i++) {
            checkCancelled(cancelled); String id=ids.get(i); var scores=inferred.get(i);
            for(String target:affinity.explicitNeighbors(id)) { int j=index.get(target); explicit.get(i).add(j); reverseExplicit.get(j).add(i); }
            for(var c:affinity.anchorCandidates(id)) scores.merge(index.get(c.targetId()),c.score(),Math::max);
            for(var c:affinity.crossComponentAnchorCandidates(id)) scores.merge(index.get(c.targetId()),c.score(),Math::max);
            for(int j:scores.keySet())reverseAffinity.get(j).add(i);
        }
        // Explicit wave to closure, then affinity wave; each assignment uses all supported
        // branch candidates in that wave. No whole-graph rescans for a deep attachment chain.
        TreeSet<Integer> direct=new TreeSet<>(), indirect=new TreeSet<>();
        for(int i:order)activate(i,owner,reverseExplicit,reverseAffinity,direct,indirect);
        Map<Integer,Basis> basis=new HashMap<>(); int round=0;
        while(!direct.isEmpty()||!indirect.isEmpty()) {
            checkCancelled(cancelled); boolean real=!direct.isEmpty(); var pending=real?direct:indirect;
            List<Integer> wave=new ArrayList<>(pending); pending.clear(); List<Assignment> chosen=new ArrayList<>(); round++;
            for(int i:wave) {
                checkCancelled(cancelled); if(owner[i]>=0)continue;
                SortedMap<Integer,Double> targets=new TreeMap<>();
                if(real) { for(int j:explicit.get(i))if(owner[j]>=0)targets.put(j,1.0); }
                else { for(var t:inferred.get(i).entrySet())if(owner[t.getKey()]>=0)targets.put(t.getKey(),t.getValue()); }
                if(targets.isEmpty())continue;
                SortedMap<Integer,Double> votes=new TreeMap<>();
                targets.forEach((j,w)->votes.merge(owner[j],w,Double::sum));
                if(real) for(var t:inferred.get(i).entrySet())if(votes.containsKey(owner[t.getKey()]))votes.merge(owner[t.getKey()],.25*t.getValue(),Double::sum);
                int branch=-1; double best=-1; for(var v:votes.entrySet())if(v.getValue()>best){branch=v.getKey();best=v.getValue();}
                int target=-1,count=0; best=-1;
                for(var t:targets.entrySet())if(owner[t.getKey()]==branch){count++; double w=t.getValue()+.25*inferred.get(i).getOrDefault(t.getKey(),0.0); if(w>best){best=w;target=t.getKey();}}
                chosen.add(new Assignment(i,branch,target,count,real));
            }
            for(var a:chosen) { int i=a.node(); owner[i]=a.branch(); parent[i]=a.target(); order.add(i); basis.put(i,new Basis(a.explicit(),ids.get(a.target()),a.count(),round)); }
            for(var a:chosen){direct.remove(a.node());indirect.remove(a.node());activate(a.node(),owner,reverseExplicit,reverseAffinity,direct,indirect);}
        }
        // Include contextual attachments in the population allocated to each subtree.
        List<List<Integer>> members=new ArrayList<>(m), children=new ArrayList<>(n);
        for(int i=0;i<m;i++)members.add(new ArrayList<>()); for(int i=0;i<n;i++)children.add(new ArrayList<>());
        for(int i=0;i<n;i++)if(owner[i]>=0){members.get(owner[i]).add(i); if(parent[i]>=0)children.get(parent[i]).add(i);}
        int[] mass=new int[n], subCount=new int[n]; double[][] subRef=new double[n][3];
        for(int j=order.size()-1;j>=0;j--) { checkCancelled(cancelled); int i=order.get(j); mass[i]=1; if(ref[i]!=null){subCount[i]=1;add(subRef[i],ref[i],1);} for(int c:children.get(i)){mass[i]+=mass[c];subCount[i]+=subCount[c];add(subRef[i],subRef[c],1);} }
        for(int i:order)if(subCount[i]>0)for(int k=0;k<3;k++)subRef[i][k]/=subCount[i];
        Set<Integer> selected=new HashSet<>(); for(var a:source.assertions())selected.add(a.link().edgeIndex());
        List<Edge> edges=new ArrayList<>(); List<List<Edge>> localEdges=new ArrayList<>(m); List<List<Link>> localAffinity=new ArrayList<>(m);
        for(int o=0;o<m;o++){localEdges.add(new ArrayList<>());localAffinity.add(new ArrayList<>());}
        SortedMap<Pair,double[]> quotient=new TreeMap<>();
        if(graph.getEdges()!=null)for(int k=0;k<graph.getEdges().size();k++) {
            checkCancelled(cancelled); GraphEdge e=graph.getEdges().get(k); if(e==null)continue; Integer i=index.get(e.getStartID()),j=index.get(e.getEndID());
            if(i==null||j==null||i.equals(j)||owner[i]<0||owner[j]<0)continue;
            Edge edge=new Edge(i,j,k,selected.contains(k)); edges.add(edge);
            if(owner[i]==owner[j])localEdges.get(owner[i]).add(edge); else { double[] w=quotient.computeIfAbsent(Pair.of(owner[i],owner[j]),p->new double[3]); w[0]++; if(edge.hierarchy())w[1]++; }
        }
        // Canonical ordering avoids input edge order affecting solver accumulation.
        Comparator<Edge> edgeOrder=Comparator.comparingInt(Edge::a).thenComparingInt(Edge::b).thenComparing(Edge::hierarchy);
        for(var list:localEdges)list.sort(edgeOrder);
        for(int i=0;i<n;i++) { checkCancelled(cancelled); if(owner[i]<0)continue; for(var a:inferred.get(i).entrySet()) { int j=a.getKey(); if(owner[j]<0)continue;
            if(owner[i]==owner[j])localAffinity.get(owner[i]).add(new Link(i,j,.12*a.getValue(),0));
            else quotient.computeIfAbsent(Pair.of(owner[i],owner[j]),p->new double[3])[2]+=.5*a.getValue();
        }}
        List<List<Link>> coarseAdj=new ArrayList<>(m); for(int i=0;i<m;i++)coarseAdj.add(new ArrayList<>());
        List<Link> coarse=new ArrayList<>(); quotient.forEach((p,w)->{double v=Math.log1p(w[0])+.7*Math.log1p(w[1])+.1*Math.log1p(w[2]); Link l=new Link(p.a(),p.b(),v,0);coarse.add(l);coarseAdj.get(p.a()).add(l);coarseAdj.get(p.b()).add(l);});
        double[][] anchor=new double[m][]; TreeSet<Integer> frontier=new TreeSet<>();
        for(int o=0;o<m;o++){double[] sum=new double[3];int count=0;for(int i:members.get(o))if(ref[i]!=null){add(sum,ref[i],1);count++;} if(count>0){anchor[o]=scale(sum,1.0/count);frontier.add(o);}}
        // Propagate anchors only along the supported quotient, synchronously by wave.
        while(!frontier.isEmpty()) {
            checkCancelled(cancelled); TreeSet<Integer> next=new TreeSet<>();
            for(int o:frontier)for(Link l:coarseAdj.get(o)){int j=l.a()==o?l.b():l.a();if(anchor[j]==null)next.add(j);}
            Map<Integer,double[]> additions=new TreeMap<>();
            for(int o:next){double[] sum=new double[3];double w=0;for(Link l:coarseAdj.get(o)){int j=l.a()==o?l.b():l.a();if(anchor[j]!=null){add(sum,anchor[j],l.weight());w+=l.weight();}}if(w>0)additions.put(o,scale(sum,1/w));}
            additions.forEach((o,p)->anchor[o]=p);frontier=new TreeSet<>(additions.keySet());
        }
        // Subdivide each branch volume and optimize its local chart independently.
        // True hierarchy links receive additional weight; all other real internal
        // links and eligible contextual affinities also contribute to the objective.
        double[][] local=new double[n][]; double[] radii=new double[m]; int[] slot=new int[n];
        for(int o=0;o<m;o++) {
            checkCancelled(cancelled); if(anchor[o]==null)continue; List<Integer> mem=members.get(o); int size=mem.size(), root=roots.get(o);
            double radius=UNIT*Math.cbrt(size), half=.93*radius/Math.sqrt(3);
            allocate(root,children,mass,ref,subRef,local,half,cancelled);
            double[] start=new double[size*3]; for(int k=0;k<size;k++){int i=mem.get(k);slot[i]=k;System.arraycopy(local[i],0,start,k*3,3);}
            List<Link> stress=new ArrayList<>(), affinities=new ArrayList<>(), radial=new ArrayList<>();
            for(Edge e:localEdges.get(o))stress.add(new Link(slot[e.a()],slot[e.b()],e.hierarchy()?2:1,.075+.023*Math.cbrt(Math.max(mass[e.a()],mass[e.b()]))));
            for(Link l:localAffinity.get(o))affinities.add(new Link(slot[l.a()],slot[l.b()],l.weight(),0));
            for(int i:mem)if(depth[i]>=0&&parent[i]>=0&&depth[parent[i]]>=0&&depth[i]>depth[parent[i]])radial.add(new Link(slot[i],slot[parent[i]],4,.012));
            int rootSlot=slot[root]; double[] cr=new double[size];Arrays.fill(cr,.030);
            double[] result=size==1?start:ContextGraphPackingOptimizer.minimize(start,(x,g)->{
                double f=0; for(Link l:stress)f+=spring(x,g,l,false,false); for(Link l:affinities)f+=spring(x,g,l,false,false);
                f+=repulsion(x,g,cr,0,5,cancelled);
                for(Link l:radial)f+=radialOrder(x,g,l,rootSlot);
                for(int k=0;k<x.length;k++){double d=x[k]-start[k];f+=.35*d*d;g[k]+=.7*d;}
                for(int k=0;k<size;k++)f+=bound(x,g,k,radius*.94,40);
                return f;
            },85,cancelled);
            double extent=0;for(int k=0;k<size;k++){int i=mem.get(k);local[i]=Arrays.copyOfRange(result,k*3,k*3+3);extent=Math.max(extent,norm(local[i]));}
            radii[o]=Math.max(radius*.8,extent+.028);
        }
        // Optimize only anchored branches; sparse quotient and sweep-and-prune collisions.
        List<Integer> active=new ArrayList<>(); int[] coarseSlot=new int[m];Arrays.fill(coarseSlot,-1);
        for(int o=0;o<m;o++)if(anchor[o]!=null){coarseSlot[o]=active.size();active.add(o);}
        double[] initial=new double[3*active.size()], cr=new double[active.size()], tether=new double[active.size()];
        for(int k=0;k<active.size();k++){int o=active.get(k);System.arraycopy(scale(anchor[o],1.22),0,initial,k*3,3);cr[k]=radii[o];tether[k]=.7*(.35+.07*Math.cbrt(members.get(o).size()));}
        List<Link> attraction=new ArrayList<>();for(Link l:coarse){int a=coarseSlot[l.a()],b=coarseSlot[l.b()];if(a>=0&&b>=0)attraction.add(new Link(a,b,4*l.weight(),cr[a]+cr[b]+.035+.1*distance(initial,a,b)));}
        double[] centers=active.isEmpty()?initial:ContextGraphPackingOptimizer.minimize(initial,(x,g)->{
            double f=0;for(int k=0;k<x.length;k++){double d=x[k]-initial[k];f+=tether[k/3]*d*d;g[k]+=2*tether[k/3]*d;}
            for(Link l:attraction)f+=spring(x,g,l,true,false);
            f+=repulsion(x,g,cr,.018,100,cancelled);
            for(int k=0;k<cr.length;k++)f+=bound(x,g,k,3.25-cr[k],20);
            return f;
        },400,cancelled);
        // Apply the requested signed scales after identity packing. Do not repack
        // to compensate for an extreme user choice. Radial distribution remains
        // the existing display-only transformation in the controller.
        double distance=params.classicDistanceScale(), angular=params.classicAngularScale();
        Map<String,double[]> positions=new LinkedHashMap<>(); Map<String,Basis> placedBasis=new LinkedHashMap<>(); Set<Pair> contextualEdges=new HashSet<>();
        Set<Coordinate> unique=new HashSet<>(); int hc=0,cc=0,coincident=0,ec=0,ac=0;
        for(int o:active){checkCancelled(cancelled);double[] center=Arrays.copyOfRange(centers,3*coarseSlot[o],3*coarseSlot[o]+3), axis=unit(center);
            double[] p=exp(scale(center,distance));
            for(int i:members.get(o)){checkCancelled(cancelled); double[] q=exp(scale(angular==1?local[i]:spread(local[i],axis,angular),distance));
                double[] point=ContextGraphHyperbolicMath.add(p,q); double r=norm(point); if(r>CAP){point=scale(point,CAP/r);if(depth[i]>=0)hc++;else cc++;}
                if(!ContextGraphHyperbolicMath.insideBall(point))throw new IllegalStateException("Invalid local hierarchy position");
                positions.put(ids.get(i),point); if(!unique.add(new Coordinate(Math.round(point[0]*1e10),Math.round(point[1]*1e10),Math.round(point[2]*1e10))))coincident++;
                Basis b=basis.get(i);if(b!=null){placedBasis.put(ids.get(i),b);if(b.explicit()){ec++;contextualEdges.add(Pair.of(i,parent[i]));}else ac++;}
            }
        }
        Set<GraphEdge> backbone=Collections.newSetFromMap(new IdentityHashMap<>());
        if(graph.getEdges()!=null){for(int k:selected)if(k>=0&&k<graph.getEdges().size())backbone.add(graph.getEdges().get(k));for(Edge e:edges)if(contextualEdges.contains(Pair.of(e.a(),e.b())))backbone.add(graph.getEdges().get(e.index()));}
        var layout=new ContextGraphHyperbolicLayout.LayoutResult(Collections.unmodifiableMap(positions),Collections.unmodifiableSet(backbone),classic.communities(),classic.communityCount(),hc+cc);
        return new Result(layout,source,placedBasis,ec,ac,hc,cc,coincident,UNIT);
    }

    private static void activate(int i,int[] owner,List<List<Integer>> explicit,List<List<Integer>> inferred,Set<Integer> direct,Set<Integer> indirect){for(int j:explicit.get(i))if(owner[j]<0)direct.add(j);for(int j:inferred.get(i))if(owner[j]<0)indirect.add(j);}
    private static List<Item> items(int i,List<List<Integer>> children,int[] mass,double[][] ref,double[][] subRef){List<Item> items=new ArrayList<>();items.add(new Item(i,true,1,ref[i]==null?subRef[i]:ref[i]));for(int j:children.get(i))items.add(new Item(j,false,mass[j],subRef[j]));return items;}
    private static void allocate(int root,List<List<Integer>> children,int[] mass,double[][] ref,double[][] subRef,double[][] local,double half,BooleanSupplier cancelled){
        ArrayDeque<Box> stack=new ArrayDeque<>();stack.push(new Box(items(root,children,mass,ref,subRef),new double[]{-half,-half,-half},new double[]{half,half,half}));
        while(!stack.isEmpty()){checkCancelled(cancelled);Box b=stack.pop();List<Item> list=b.items();double[] lo=b.lo(),hi=b.hi();
            if(list.size()==1){Item i=list.getFirst();if(i.own())local[i.node()]=scale(new double[]{lo[0]+hi[0],lo[1]+hi[1],lo[2]+hi[2]},.5);else stack.push(new Box(items(i.node(),children,mass,ref,subRef),lo,hi));continue;}
            int axis=0;for(int k=1;k<3;k++)if(hi[k]-lo[k]>hi[axis]-lo[axis])axis=k;final int a=axis;
            list=new ArrayList<>(list);list.sort(Comparator.comparingDouble((Item i)->i.reference()[a]).thenComparingInt(Item::node).thenComparing(Item::own));
            int total=list.stream().mapToInt(Item::mass).sum(), sum=0,best=0,split=1;double err=Double.POSITIVE_INFINITY;
            for(int k=1;k<list.size();k++){sum+=list.get(k-1).mass();double d=Math.abs(sum-total*.5);if(d<err){err=d;split=k;best=sum;}}
            double mid=lo[a]+(hi[a]-lo[a])*best/total;double[] left=hi.clone(),right=lo.clone();left[a]=mid;right[a]=mid;
            stack.push(new Box(list.subList(split,list.size()),right,hi));stack.push(new Box(list.subList(0,split),lo,left));
        }
    }
    private static double spring(double[] x,double[] g,Link l,boolean attractionOnly,boolean repulsionOnly){int a=l.a()*3,b=l.b()*3;double dx=x[a]-x[b],dy=x[a+1]-x[b+1],dz=x[a+2]-x[b+2],d=Math.sqrt(dx*dx+dy*dy+dz*dz),res=d-l.length();if(attractionOnly&&res<=0||repulsionOnly&&res>=0)return 0;
        if(d<1e-12){if(res<0){int axis=Math.floorMod(l.a()*31+l.b()*17,3);double f=2*l.weight()*res;g[a+axis]+=f;g[b+axis]-=f;}return l.weight()*res*res;}
        double f=2*l.weight()*res/d;g[a]+=f*dx;g[a+1]+=f*dy;g[a+2]+=f*dz;g[b]-=f*dx;g[b+1]-=f*dy;g[b+2]-=f*dz;return l.weight()*res*res;}
    private static double repulsion(double[] x,double[] g,double[] radii,double gap,double weight,BooleanSupplier cancelled){
        int n=radii.length; Integer[] order=new Integer[n];for(int i=0;i<n;i++)order[i]=i;
        Arrays.sort(order,Comparator.comparingDouble((Integer i)->x[3*i]-radii[i]).thenComparingInt(i->i));double f=0;
        for(int u=0;u<n;u++){if((u&63)==0)checkCancelled(cancelled);int i=order[u];double right=x[i*3]+radii[i]+gap;
            for(int v=u+1;v<n;v++){if((v&1023)==0)checkCancelled(cancelled);int j=order[v];if(x[3*j]-radii[j]>right)break;double d=radii[i]+radii[j]+gap;if(Math.abs(x[3*i+1]-x[3*j+1])>=d||Math.abs(x[3*i+2]-x[3*j+2])>=d)continue;f+=spring(x,g,new Link(i,j,weight,d),false,true);}}
        return f;
    }
    private static double radialOrder(double[] x,double[] g,Link l,int root){int a=l.a()*3,b=l.b()*3,r=root*3;double da=distance(x,l.a(),root),db=distance(x,l.b(),root),v=db+l.length()-da;if(v<=0)return 0;double f=2*l.weight()*v;for(int k=0;k<3;k++){double ga=-f*(x[a+k]-x[r+k])/Math.max(1e-12,da),gb=f*(x[b+k]-x[r+k])/Math.max(1e-12,db);g[a+k]+=ga;g[b+k]+=gb;g[r+k]-=ga+gb;}return l.weight()*v*v;}
    private static double bound(double[] x,double[] g,int i,double radius,double weight){int a=i*3;double r=Math.sqrt(x[a]*x[a]+x[a+1]*x[a+1]+x[a+2]*x[a+2]),v=Math.max(0,r-Math.max(0,radius));if(v<=0)return 0;double f=2*weight*v/Math.max(1e-12,r);for(int k=0;k<3;k++)g[a+k]+=f*x[a+k];return weight*v*v;}
    private static double distance(double[] x,int i,int j){int a=i*3,b=j*3;double dx=x[a]-x[b],dy=x[a+1]-x[b+1],dz=x[a+2]-x[b+2];return Math.sqrt(dx*dx+dy*dy+dz*dz);}
    private static void add(double[] a,double[] b,double w){for(int k=0;k<3;k++)a[k]+=w*b[k];}
    private static double norm(double[] p){return Math.sqrt(ContextGraphHyperbolicMath.dot(p,p));}
    private static double[] scale(double[] p,double s){return new double[]{p[0]*s,p[1]*s,p[2]*s};}
    private static double[] unit(double[] p){double r=norm(p);return r<1e-12?new double[]{1,0,0}:scale(p,1/r);}
    private static double[] log(double[] p){double r=norm(p);return scale(p,r<1e-12?2:Math.log((1+r)/(1-r))/r);}
    private static double[] exp(double[] p){double r=norm(p);return scale(p,r<1e-12?.5:Math.min(1-1e-6,Math.tanh(r/2))/r);}
    /** Signed angular displacement around the contextual branch axis, preserving local radii. */
    private static double[] spread(double[] p,double[] axis,double multiplier){double r=norm(p);if(r<1e-12)return p.clone();double[] u=scale(p,1/r);double dot=Math.max(-1,Math.min(1,ContextGraphHyperbolicMath.dot(u,axis)));double theta=Math.copySign(Math.min(Math.PI,Math.acos(dot)*Math.abs(multiplier)),multiplier);double[] tangent=u.clone();add(tangent,axis,-dot);if(norm(tangent)<1e-12){tangent=Math.abs(axis[0])<.8?new double[]{1,0,0}:new double[]{0,1,0};add(tangent,axis,-ContextGraphHyperbolicMath.dot(tangent,axis));}tangent=unit(tangent);double[] q=scale(axis,r*Math.cos(theta));add(q,tangent,r*Math.sin(theta));return q;}
}
