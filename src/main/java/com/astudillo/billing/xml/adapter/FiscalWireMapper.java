package com.astudillo.billing.xml.adapter;

import com.astudillo.billing.document.domain.FiscalDocument;
import com.astudillo.billing.shared.domain.DocumentType;
import java.util.List;

/** Each issuing story provides the mapping from its accepted English snapshot to the ordered wire body. */
public interface FiscalWireMapper {
    DocumentType type();
    WireBody map(FiscalDocument accepted);

    record AdditionalField(String name,String value) {
        public AdditionalField {
            if(name==null || name.isBlank() || value==null) throw new IllegalArgumentException("An additional field needs a name and value.");
        }
    }

    record WireBody(List<WireElement> children,List<AdditionalField> additionalFields) {
        public WireBody {
            children=List.copyOf(children);
            additionalFields=List.copyOf(additionalFields);
        }
    }
}
