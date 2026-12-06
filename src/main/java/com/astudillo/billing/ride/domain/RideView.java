package com.astudillo.billing.ride.domain;

import java.util.List;

/** Typed, escaped presentation model. All values are display text, not executable markup. */
public record RideView(String title,String accessKey,String barcodeDataUri,List<Fact> identity,List<Fact> issuer,List<Section> sections) {
    public RideView{
        identity=List.copyOf(identity);issuer=List.copyOf(issuer);sections=List.copyOf(sections);
    }
    public record Fact(String label,String value){}
    public record Section(String title,List<Fact> facts,List<Table> tables){
        public Section{facts=List.copyOf(facts);tables=List.copyOf(tables);}
    }
    public record Table(String title,List<String> columns,List<Row> rows){
        public Table{
            columns=List.copyOf(columns);rows=List.copyOf(rows);
            int width=columns.size();
            if(rows.stream().anyMatch(row->row.cells().size()!=width))
                throw new IllegalArgumentException("RIDE row width mismatch.");
        }
    }
    public record Row(List<String> cells){public Row{cells=List.copyOf(cells);}}
}
