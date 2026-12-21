package app.transfur;

import android.app.Activity;
import android.os.Bundle;
import android.text.*;
import android.view.*;
import android.widget.*;

public final class HelpActivity extends Activity {
    EditText search;
    ListView topics;
    String selected;
    private int dp(int value) { return Math.round(value*getResources().getDisplayMetrics().density); }
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle("TransFur Help");
        LinearLayout page=new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16),dp(8),dp(16),0);
        page.setOnApplyWindowInsetsListener((v,i)->{
            v.setPadding(dp(16)+i.getSystemWindowInsetLeft(),dp(8)+i.getSystemWindowInsetTop(),
                dp(16)+i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom());
            return i;
        });
        LinearLayout header=new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading=new TextView(this);
        heading.setText("Help");
        heading.setTextSize(24);
        heading.setTextColor(getColor(R.color.fox));
        heading.setTypeface(null,android.graphics.Typeface.BOLD);
        header.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        Button close=new Button(this);
        close.setText("Done");
        close.setAllCaps(false);
        close.setBackgroundResource(R.drawable.selected_tab);
        close.setTextColor(getColor(R.color.on_selection));
        close.setOnClickListener(v->finish());
        header.addView(close);
        page.addView(header);
        search=new EditText(this);
        search.setSingleLine(true);
        search.setHint("Search Help");
        page.addView(search);
        topics=new ListView(this);
        topics.setBackgroundResource(R.color.surface);
        page.addView(topics,new LinearLayout.LayoutParams(-1,0,1));
        TextView empty=new TextView(this);
        empty.setText("No matching topics. Try fewer words.");
        page.addView(empty);
        topics.setEmptyView(empty);
        setContentView(page);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            public void onTextChanged(CharSequence s,int start,int before,int count) {
                topics.setAdapter(new ArrayAdapter<>(HelpActivity.this,android.R.layout.simple_list_item_1,Guide.search(s.toString())));
            }
            public void afterTextChanged(Editable e) {}
        });
        topics.setOnItemClickListener((parent,v,index,id)->open((Guide)parent.getItemAtPosition(index)));
        search.setText(state==null?"":state.getString("query",""));
        if(state!=null) for(Guide item:Guide.search(""))
            if(item.title.equals(state.getString("selected"))) { open(item); break; }
    }
    void open(Guide item) {
        selected=item.title;
        android.app.AlertDialog dialog=new android.app.AlertDialog.Builder(this)
            .setTitle(item.title).setMessage(item.body).setPositiveButton("Back to topics",null)
            .setOnDismissListener(d->selected=null).show();
        TextView body=dialog.findViewById(android.R.id.message);
        if(body!=null) body.setTextIsSelectable(true);
    }
    protected void onSaveInstanceState(Bundle state) {
        state.putString("query",search.getText().toString());
        state.putString("selected",selected);
        super.onSaveInstanceState(state);
    }
}
