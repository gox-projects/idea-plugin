#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <dlfcn.h>
#include <stdint.h>
typedef void(*fn_void)(void);
typedef char*(*fn_open)(const char*,const char*,uint64_t,uint64_t,uint64_t,int*);
typedef char*(*fn_q3)(const char*,int,int);
typedef char*(*fn_q2)(const char*,uint64_t);
typedef void(*fn_free)(void*);
int main(void){
  void*h=dlopen("/workspace/idea-plugin/native/libgoxnative.so",RTLD_NOW|RTLD_GLOBAL);
  if(!h){printf("dlopen FAIL %s\n",dlerror());return 2;}
  fn_void init=(fn_void)dlsym(h,"GxInit"); fn_open open=(fn_open)dlsym(h,"GxOpen");
  fn_q3 hover=(fn_q3)dlsym(h,"GxHover"), def=(fn_q3)dlsym(h,"GxDefinition");
  fn_q2 hoverNode=(fn_q2)dlsym(h,"GxHoverNode"); fn_free freep=(fn_free)dlsym(h,"GxFree");
  init(); printf("[C] init OK\n");
  FILE*f=fopen("/workspace/gx-ide-test/doc-6101.gx","rb");fseek(f,0,SEEK_END);long n=ftell(f);fseek(f,0,SEEK_SET);
  char*src=malloc(n+1);fread(src,1,n,f);src[n]=0;fclose(f);
  int snapLen=0; char*snap=open("file:///doc-6101.gx",src,1,61001,6101,&snapLen);
  printf("[C] GxOpen -> snapshot bytes=%d (first4=%02x %02x %02x %02x)\n",snapLen,
    snapLen>=4?(unsigned char)snap[0]:0,snapLen>=4?(unsigned char)snap[1]:0,snapLen>=4?(unsigned char)snap[2]:0,snapLen>=4?(unsigned char)snap[3]:0);
  if(snap)freep(snap);
  char*hv=hover("file:///doc-6101.gx",6,17); printf("[C] GxHover(6:17) -> %s\n",hv?hv:"(null)"); if(hv)freep(hv);
  char*df=def("file:///doc-6101.gx",6,17); printf("[C] GxDefinition(6:17) -> %s\n",df?df:"(null)"); if(df)freep(df);
  char*hn=hoverNode("file:///doc-6101.gx",0); printf("[C] GxHoverNode(0) -> %s\n",hn?hn:"(null)"); if(hn)freep(hn);
  free(src); printf("[C] DONE\n"); return 0;
}
