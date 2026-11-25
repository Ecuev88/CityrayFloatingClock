package ru.ecuev.cityrayfloatingclock;
final class TemperatureMathChecks {
    public static void main(String[] args) {
        double[] raw={22.4,22.5,-12.4,-12.5,-0.3,0.5,-0.5,-0.0,0,0.49,-0.49,99.5,-60,100};
        int[] expected={22,23,-12,-13,0,1,-1,0,0,0,0,100,-60,100};
        int count=0;
        for(int i=0;i<raw.length;i++){if(TemperatureMath.round(raw[i])!=expected[i])throw new AssertionError(raw[i]);count++;}
        for(double v:new double[]{Double.NaN,Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY,-61,101}){if(TemperatureMath.valid(v))throw new AssertionError(v);count++;}
        if(!TemperatureMath.label(0).equals("0°")||!TemperatureMath.label(-13).equals("−13°")||!TemperatureMath.label(22).equals("+22°"))throw new AssertionError("labels");count+=3;
        System.out.println("TemperatureMath: "+count+" checks passed");
    }
}
