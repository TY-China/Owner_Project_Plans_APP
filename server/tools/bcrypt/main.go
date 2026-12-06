// 运维小工具：生成 ADMIN_PASS_HASH 用的 bcrypt 哈希。
//
//	cd server && go run ./tools/bcrypt '你的管理员密码'
//
// 输出（$2a$12$...）直接粘进 .env 的 ADMIN_PASS_HASH。
// 它是独立目录下的 main 包，不影响 server 本身的编译产物。
package main

import (
	"bufio"
	"fmt"
	"os"
	"strings"

	"golang.org/x/crypto/bcrypt"
)

func main() {
	password := strings.Join(os.Args[1:], " ")
	if password == "" {
		fmt.Fprint(os.Stderr, "请输入管理员密码: ")
		line, err := bufio.NewReader(os.Stdin).ReadString('\n')
		if err != nil {
			fmt.Fprintln(os.Stderr, "\n读取密码失败:", err)
			os.Exit(1)
		}
		password = strings.TrimSpace(line)
	}
	if len(password) < 8 {
		fmt.Fprintln(os.Stderr, "密码太短，至少 8 位")
		os.Exit(1)
	}

	hash, err := bcrypt.GenerateFromPassword([]byte(password), 12)
	if err != nil {
		fmt.Fprintln(os.Stderr, "生成哈希失败:", err)
		os.Exit(1)
	}
	fmt.Println(string(hash))
}
