package edu.jhuapl.trinity.javafx.javafx3d.contextgraph;

import java.util.*;
import java.util.function.BooleanSupplier;
import static edu.jhuapl.trinity.javafx.javafx3d.contextgraph.ContextGraphSourceHierarchyCatalog.checkCancelled;

/** Small dependency-free limited-memory BFGS solver for the local hierarchy packing objectives. */
final class ContextGraphPackingOptimizer {
    private ContextGraphPackingOptimizer() { }
    @FunctionalInterface interface Objective { double evaluate(double[] x, double[] gradient); }
    private record Step(double[] s, double[] y, double rho) { }
    static double[] minimize(double[] initial, Objective objective, int iterations, BooleanSupplier cancelled) {
        checkCancelled(cancelled);
        double[] x=initial.clone(), g=new double[x.length];
        double f=objective.evaluate(x,g);
        if (!Double.isFinite(f)) throw new IllegalStateException("Nonfinite initial packing objective");
        List<Step> history=new ArrayList<>(10);
        for(int iteration=0;iteration<iterations;iteration++) {
            checkCancelled(cancelled);
            double[] d=g.clone(), alpha=new double[history.size()];
            for(int j=history.size()-1;j>=0;j--) {
                Step h=history.get(j); alpha[j]=h.rho()*dot(h.s(),d); axpy(d,h.y(),-alpha[j]);
            }
            if(!history.isEmpty()) {
                Step h=history.getLast(); double scale=dot(h.s(),h.y())/Math.max(1e-30,dot(h.y(),h.y()));
                for(int k=0;k<d.length;k++) d[k]*=scale;
            }
            for(int j=0;j<history.size();j++) {
                Step h=history.get(j); axpy(d,h.s(),alpha[j]-h.rho()*dot(h.y(),d));
            }
            for(int k=0;k<d.length;k++) d[k]=-d[k];
            double slope=dot(g,d);
            if(!Double.isFinite(slope)||slope>=0) { history.clear(); for(int k=0;k<d.length;k++) d[k]=-g[k]; slope=-dot(g,g); }
            if(!Double.isFinite(slope)||-slope<1e-18) break;
            double step=history.isEmpty()?Math.min(1,1/Math.max(1,Math.sqrt(dot(d,d)))):1;
            double[] trial=new double[x.length], ng=new double[x.length]; double nf=Double.POSITIVE_INFINITY;
            boolean accepted=false;
            for(int line=0;line<28;line++) {
                checkCancelled(cancelled);
                for(int k=0;k<x.length;k++) trial[k]=x[k]+step*d[k];
                Arrays.fill(ng,0); nf=objective.evaluate(trial,ng);
                if(Double.isFinite(nf)&&nf<=f+1e-4*step*slope) { accepted=true; break; }
                step*=0.5;
            }
            if(!accepted) break; // keep the last accepted, finite iterate
            double[] s=new double[x.length], y=new double[x.length];
            for(int k=0;k<x.length;k++) { s[k]=trial[k]-x[k]; y[k]=ng[k]-g[k]; }
            double sy=dot(s,y);
            if(sy>1e-12*Math.sqrt(dot(s,s)*dot(y,y))) {
                if(history.size()==10) history.removeFirst(); history.add(new Step(s,y,1/sy));
            }
            double change=f-nf; x=trial; g=ng; f=nf;
            if(change<=1e-10*Math.max(1,Math.abs(f))) break;
        }
        return x;
    }
    private static double dot(double[] a,double[] b) { double s=0; for(int i=0;i<a.length;i++)s+=a[i]*b[i]; return s; }
    private static void axpy(double[] a,double[] b,double w) { for(int i=0;i<a.length;i++) a[i]+=w*b[i]; }
}
