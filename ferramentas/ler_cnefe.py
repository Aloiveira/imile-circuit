"""Lê os .zip do CNEFE 2022 (IBGE) e resume por rua, CEP e número. Uso: python ler_cnefe.py <pasta>"""
import sys,zipfile,csv,io,collections,pickle,time
D=sys.argv[1]; F={'EM':'3515004_EMBU','IT':'3522208_ITAPECERICA_DA_SERRA','TS':'3552809_TABOAO_DA_SERRA','SP':'3550308_SAO_PAULO'}
R=collections.defaultdict(lambda:[0,0.0,0.0]); t=time.time()
for c,f in F.items():
    with zipfile.ZipFile(f"{D}/{f}.zip") as z, z.open(f+'.csv') as h:
        r=csv.reader(io.TextIOWrapper(h,encoding='utf-8',errors='replace',newline=''),delimiter=';'); H=next(r)
        if c=='EM': print(H); 
        ix=[H.index(x) for x in ('NOM_TIPO_SEGLOGR','NOM_TITULO_SEGLOGR','NOM_SEGLOGR','DSC_LOCALIDADE','CEP','NUM_ENDERECO','LATITUDE','LONGITUDE')]
        n=0
        for row in r:
            a=[row[i].strip() for i in ix]; n+=1
            v=R[(c,*a[:6])]
            try: v[0]+=1; v[1]+=float(a[6]); v[2]+=float(a[7])
            except ValueError: v[0]-=1
    print(c,n,len(R),round(time.time()-t),flush=True)
pickle.dump(dict(R),open(f"{D}/ruas.pkl","wb"))
