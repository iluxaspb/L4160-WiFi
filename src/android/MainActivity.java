package local.l4160;

import android.app.*;
import android.content.DialogInterface;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.net.ConnectivityManager;
import android.net.nsd.NsdManager;
import android.os.*;
import android.text.*;
import android.text.method.DigitsKeyListener;
import android.view.*;
import android.widget.*;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

@SuppressWarnings("deprecation")
public final class MainActivity extends Activity {
    private static final int INK=0xff132f46, BLUE=0xff035eac, MUTED=0xff455f73, TEAL=0xff00776e, WARN=0xffa63613;
    private static final AtomicBoolean WRITING = new AtomicBoolean();
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Locale russian=new Locale("ru","RU");
    private Button search, manual, reset;
    private ProgressBar spinner;
    private TextView status, device, first, second;
    private ProgressBar mainGauge, edgeGauge;
    private LinearLayout panel;
    private Wifi selected;
    private Printer.Levels levels;
    private String address;
    private Discovery discovery;
    private final java.util.Map<String,Button> rows=new java.util.LinkedHashMap<>();
    private LinearLayout printers;
    private ScrollView scroll;
    private ReadTask checking;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final Runnable readTimeout=()->cancelCheck("Время проверки истекло. Проверьте доступность SNMP.");
    private boolean busy;

    private int dp(int n) { return Math.round(n*getResources().getDisplayMetrics().density); }
    private LinearLayout column(int padding) {
        LinearLayout col=new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(padding),dp(padding),dp(padding),dp(padding));
        return col;
    }
    private <T extends View> T add(LinearLayout parent,T view,int space) {
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(space);
        parent.addView(view,lp);
        return view;
    }
    private TextView text(LinearLayout parent,String label,int size,int color,int gap) {
        TextView v=add(parent,new TextView(this),gap);
        v.setText(label); v.setTextSize(size); v.setTextColor(color);
        if(size>=18) v.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        v.setLineSpacing(0,1.08f);
        return v;
    }
    private Button button(LinearLayout p,String label,int color,View.OnClickListener click) {
        Button b=add(p,new Button(this),8);
        b.setAllCaps(false); b.setText(label); b.setTextSize(16); b.setMinHeight(dp(54));
        b.setTextColor(color==0?BLUE:Color.WHITE);
        b.setBackgroundTintList(ColorStateList.valueOf(color==0?0xffe1eef9:color));
        b.setOnClickListener(click);
        return b;
    }
    private ProgressBar gauge() {
        ProgressBar bar=add(panel,new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal),6);
        bar.setMax(10000); bar.getLayoutParams().height=dp(12);
        bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return bar;
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        scroll=new ScrollView(this);
        if (Build.VERSION.SDK_INT>=35) scroll.setOnApplyWindowInsetsListener((v,i)->{
            Insets a=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(a.left,a.top,a.right,a.bottom); return i;
        });
        LinearLayout page=column(22);
        scroll.addView(page,new ScrollView.LayoutParams(-1,-2));
        setContentView(scroll);
        TextView intro=text(page,getString(R.string.dedication_intro),16,INK,0);
        intro.setGravity(Gravity.CENTER);
        intro.setTypeface(Typeface.SERIF);
        intro.setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED);
        TextView recipient=text(page,getString(R.string.dedication_name),27,BLUE,2);
        recipient.setGravity(Gravity.CENTER);
        recipient.setTypeface(Typeface.SERIF,Typeface.ITALIC);
        TextView date=text(page,getString(R.string.dedication_date),14,MUTED,2);
        date.setGravity(Gravity.CENTER);
        date.setTypeface(Typeface.SERIF);

        TextView title=text(page,"L4160 Wi-Fi  1.2",22,INK,20);
        title.setCompoundDrawablesWithIntrinsicBounds(R.drawable.printer,0,0,0);
        title.setCompoundDrawablePadding(dp(14)); title.setGravity(Gravity.CENTER_VERTICAL);
        text(page,"Подключите телефон и принтер к одной сети Wi-Fi. Нажмите «Найти принтеры», затем нажмите на свой Epson в списке. Проверка ничего не меняет.",16,MUTED,6);
        search=button(page,"Найти принтеры",BLUE,v->{
            if(discovery!=null) cancelSearch();
            else if(checking!=null) cancelCheck("Проверка отменена.");
            else find();
        });
        manual=button(page,"Нет в списке? Ввести IP вручную",0,v->{cancelSearch(); manualDialog();});
        spinner=add(page,new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal),8);
        spinner.setIndeterminate(true); spinner.setVisibility(View.GONE);
        status=text(page,"",16,MUTED,12);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        panel=add(page,column(16),14); panel.setBackgroundColor(Color.WHITE);
        device=text(panel,"",18,INK,0);
        text(panel,"Основная прокладка",16,MUTED,18);
        first=text(panel,"",21,INK,2); mainGauge=gauge();
        text(panel,"Печать без полей",16,MUTED,18);
        second=text(panel,"",21,INK,2); edgeGauge=gauge();
        reset=button(panel,"Сбросить оба счётчика…",WARN,v->confirm());
        panel.setVisibility(View.GONE);
        printers=add(page,column(0),0);
        text(page,"Ошибка E-11",18,INK,20);
        text(page,"Счётчики оценивают расход ресурса, а не измеряют влажность. Сброс без замены обеих прокладок может привести к протечке чернил.",15,MUTED,5);
        message(WRITING.get()?"Идёт запись. Дождитесь окончания и проверьте показания.":"Данные остаются в вашей сети.",MUTED);
    }
    private void message(String msg,int color) { status.setTextColor(color); status.setText(msg); }
    private boolean start(String msg) {
        if (busy) return false;
        if (WRITING.get()) { message("Идёт запись. Дождитесь окончания.",WARN); return false; }
        busy=true; panel.setVisibility(View.GONE);
        for (Button row:rows.values()) row.setEnabled(false);
        search.setEnabled(false); manual.setEnabled(false); reset.setEnabled(false);
        search.setAlpha(.55f); manual.setAlpha(.55f); spinner.setVisibility(View.VISIBLE);
        message(msg,BLUE); return true;
    }
    private void ready() {
        discovery=null; busy=false; checking=null; ui.removeCallbacks(readTimeout);
        for (Button row:rows.values()) row.setEnabled(true);
        search.setText("Найти принтеры"); search.setEnabled(true); manual.setEnabled(true); reset.setEnabled(true);
        search.setAlpha(1); manual.setAlpha(1); spinner.setVisibility(View.GONE);
    }
    private void error(Exception e,boolean writing) {
        ReadTask task=checking;
        ready();
        String msg=e instanceof SocketTimeoutException ? "Принтер не ответил вовремя. Проверьте Wi-Fi и доступность SNMP."
                :e.getClass()==IOException.class && e.getMessage()!=null ? e.getMessage() : "Не удалось связаться с принтером. Проверьте Wi-Fi и локальный доступ.";
        if (e instanceof Printer.BeforeWrite) msg=e.getMessage();
        else if (writing) msg+="\nСброс не подтверждён. Возможна частичная запись. Не повторяйте сброс. Нужна сервисная проверка.";
        else if (task!=null) msg=task.failure(address)+msg;
        message(msg,WARN);
    }
    private void showGauge(ProgressBar bar,TextView text,int value,double percent) {
        int color=percent>=94?WARN:TEAL;
        text.setText(String.format(russian,"%.2f %%  ·  %d ед.",percent,value)); text.setTextColor(color);
        bar.setProgressTintList(ColorStateList.valueOf(color));
        bar.setProgress((int)Math.round(Math.min(100,percent)*100));
    }
    private void show(Wifi wifi,String ip,Printer.Levels result,boolean written) {
        ready(); selected=wifi; address=ip; levels=result;
        device.setText("Epson L4160\n"+ip+(result.identified()?"\nСер. № …"+result.suffix():""));
        showGauge(mainGauge,first,result.main,result.mainPercent());
        showGauge(edgeGauge,second,result.edge,result.edgePercent());
        reset.setVisibility(!result.identified() || result.unfinished || (result.main==0 && result.edge==0)?View.GONE:View.VISIBLE);
        panel.setVisibility(View.VISIBLE);
        if (result.unfinished) {
            message("Предыдущая запись не подтверждена. Даже два нуля не означают, что все ячейки записаны. Не повторяйте сброс. Нужна сервисная проверка.",WARN);
        } else if (!result.identified()) {
            message("Не удалось проверить серийный номер. Доступно только чтение.",WARN);
        } else if (written) {
            message("Сброс подтверждён. Оба счётчика на нуле. Выключите принтер кнопкой питания и включите снова. Проверьте, исчезла ли E-11.",TEAL);
        } else if (result.main==0 && result.edge==0) {
            message("Оба счётчика уже на нуле. Повторный сброс не нужен. Если E-11 осталась, обратитесь в сервис.",INK);
        } else message("Модель подтверждена. Сверьте последние 4 знака серийного номера с наклейкой на принтере.",TEAL);
    }
    private Wifi wifi() throws IOException { return Wifi.current(getSystemService(ConnectivityManager.class),getFilesDir()); }
    private void find() {
        if (!start("Ищу принтеры по DNS-SD и WS-Discovery… До 15 секунд.")) return;
        printers.removeAllViews(); rows.clear(); address=null; levels=null;
        try {
            Wifi wifi=wifi();
            discovery=new Discovery(getSystemService(NsdManager.class),wifi,new Discovery.Callback() {
                public void select(String ip) { checkPrinter(wifi,ip); }
                public void found(String ip,String label,Runnable click) {
                    Button row=rows.get(ip);
                    if (row==null) {
                        if (rows.isEmpty()) {
                            text(printers,"Нажмите на принтер для проверки",16,INK,14);
                            if (Build.VERSION.SDK_INT<33)
                                text(printers,"Android не указывает сеть объявления DNS-SD. Сверьте IP с экраном принтера.",14,MUTED,6);
                        }
                        row=button(printers,label,0,v->click.run());
                        row.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
                        row.setPadding(dp(16),dp(12),dp(16),dp(12));
                        rows.put(ip,row);
                    } else row.setText(label);
                    message("Найдено: "+rows.size()+". Можно выбрать принтер, не дожидаясь конца поиска.",BLUE);
                }
                public void done(int count,String note) {
                    ready();
                    if(count==0) message("Принтеры не найдены."+note+" Проверьте Wi-Fi и изоляцию клиентов роутера или введите IP вручную.",WARN);
                    else message("Найдено: "+count+". Выберите принтер по IP."+note,INK);
                }
            });
            search.setText("Остановить поиск"); search.setEnabled(true); search.setAlpha(1);
            manual.setEnabled(true); manual.setAlpha(1);
            discovery.start(getApplicationContext().getSystemService(android.net.wifi.WifiManager.class));
        } catch (IOException | RuntimeException e) { cancelSearch(); error(e,false); }
    }
    private void checkPrinter(Wifi network,String ip) {
        cancelSearch();
        if (!start(ip+"\nПроверяю модель по SNMP…")) return;
        levels=null; address=ip;
        scroll.scrollTo(0,0);
        checking=new ReadTask();
        search.setText("Отменить проверку"); search.setEnabled(true); search.setAlpha(1);
        ui.postDelayed(readTimeout,18000);
        request(network,ip,null,false,false);
    }
    private void cancelCheck(String reason) {
        if (checking==null) return;
        boolean modelConfirmed=checking.confirmed();
        checking.cancel(); ready();
        message(address+"\n"+(modelConfirmed?"Epson L4160 подтверждён. Чтение не завершено. ":"Модель не подтверждена. ")+reason,MUTED);
    }
    private void cancelSearch() {
        if(discovery!=null) { discovery.stop(); ready(); message("Поиск остановлен.",MUTED); }
    }
    private void manualDialog() {
        LinearLayout column=column(20);
        EditText field=add(column,new EditText(this),0);
        field.setHint("192.168.1.25"); field.setSingleLine(true);
        field.setKeyListener(DigitsKeyListener.getInstance("0123456789."));
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(15)});
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        new AlertDialog.Builder(this).setTitle("IPv4 принтера").setView(column)
            .setNegativeButton("Отмена",null).setPositiveButton("Проверить",(d,w)->{
                try {
                    Wifi network=wifi();
                    String ip=field.getText().toString();
                    network.destination(ip);
                    checkPrinter(network,ip);
                } catch(IOException | RuntimeException e) {
                    address=null; levels=null; panel.setVisibility(View.GONE); error(e,false);
                }
            }).show();
    }
    private void confirm() {
        if(busy || levels==null) return;
        LinearLayout box=column(18);
        text(box,"Epson L4160  •  "+address+"\nСверьте серийный номер: …"+levels.suffix()+"\nЗапись затронет оба счётчика. Не отключайте Wi-Fi и питание принтера.",16,INK,0);
        CheckBox a=add(box,new CheckBox(this),12), b=add(box,new CheckBox(this),8);
        a.setText("Я заменил основную впитывающую прокладку");
        b.setText("Я заменил впитывающую прокладку для печати без полей");
        a.setMinHeight(dp(48)); b.setMinHeight(dp(48));
        a.setFilterTouchesWhenObscured(true); b.setFilterTouchesWhenObscured(true);
        ScrollView body=new ScrollView(this); body.addView(box);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Обе прокладки заменены?").setView(body)
            .setNegativeButton("Отмена",null).setPositiveButton("Сбросить оба",(d,w)->{
                if(!a.isChecked() || !b.isChecked() || !start("Повторная проверка, запись и чтение… Не выключайте принтер.")) return;
                request(selected,address,levels,a.isChecked(),b.isChecked());
            }).show();
        Button action=dialog.getButton(DialogInterface.BUTTON_POSITIVE);
        action.setEnabled(false); action.setFilterTouchesWhenObscured(true);
        CompoundButton.OnCheckedChangeListener change=(v,checked)->action.setEnabled(a.isChecked() && b.isChecked());
        a.setOnCheckedChangeListener(change); b.setOnCheckedChangeListener(change);
    }
    private void request(Wifi wifi,String ip,Printer.Levels before,boolean main,boolean edge) {
        boolean writing=before!=null;
        if (writing && !WRITING.compareAndSet(false,true)) {ready(); message("Запись уже идёт.",WARN); return;}
        if (writing) {
            scroll.scrollTo(0,0);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        ReadTask task=checking;
        worker.execute(()->{
            try {
                Printer.Levels result=wifi.run(ip,before,main,edge,task,()->runOnUiThread(()->{
                    if (!isDestroyed() && checking==task && !writing) {
                        task.confirm(()->message(ip+"\nEpson L4160 подтверждён. Читаю счётчики и серийный номер…",BLUE));
                    }
                }));
                runOnUiThread(()->{ if(!isDestroyed() && (writing || checking==task)) show(wifi,ip,result,writing); });
            } catch(IOException | RuntimeException e) {
                runOnUiThread(()->{ if(!isDestroyed() && (writing || checking==task)) error(e,writing); });
            } finally {
                if(writing) {
                    WRITING.set(false);
                    runOnUiThread(()->getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
                }
            }
        });
    }
    @Override protected void onStop() { cancelSearch(); cancelCheck("Проверка остановлена."); super.onStop(); }
    @Override protected void onDestroy() { worker.shutdown(); super.onDestroy(); }
}
